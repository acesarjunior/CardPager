#include <Arduino.h>
#include "M5Cardputer.h"
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <ArduinoJson.h>
#include <queue>
#include "CardPagerTypes.h"

// CardPager v1.8.1 — v1.8.0 stable base + missed-call notification support
// Android is the BLE central/client. The Cardputer is the BLE peripheral/server.
static const char *SERVICE_UUID = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E";
static const char *RX_UUID      = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E";
static const char *TX_UUID      = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E";

BLECharacteristic *txCharacteristic = nullptr;
BLEAdvertising *advertising = nullptr;
volatile bool bleConnected = false;
volatile bool uiDirty = true;
SemaphoreHandle_t lineMutex;
String rxBuffer;
std::queue<String> rxLines;

static const int MAX_CONVERSATIONS = 20;
static const int MAX_HISTORY = 12;
struct Conversation {
  String id;                    // Android notification key; used for RemoteInput reply
  String title;
  String text;                  // latest text, retained for inbox preview
  bool replyable = false;
  bool answered = false;
  uint16_t unread = 0;
  uint32_t seq = 0;
  String history[MAX_HISTORY];
  String historyId[MAX_HISTORY];
  uint8_t historyCount = 0;
};
Conversation inbox[MAX_CONVERSATIONS];
int inboxCount = 0;
int selected = 0;
uint32_t seqCounter = 0;
int detailHistoryOffset = 0;    // 0 = newest page; larger = older

static const int MAX_CONTACTS = 40;
struct PhoneContact { String name; String phone; };
PhoneContact contacts[MAX_CONTACTS];
int contactCount = 0;
int contactSelected = 0;
bool contactsLoading = false;

// Keep v1.6 modes first for compatibility/readability, then add new-message modes.
enum ViewMode { VIEW_INBOX, VIEW_DETAIL, VIEW_REPLY, VIEW_CONTACTS, VIEW_NEW_COMPOSE };
ViewMode viewMode = VIEW_INBOX;
String replyBuffer;
String statusMessage = "Waiting for Android companion...";
bool bridgeReady = false;

// Temporary call overlay. It is deliberately independent of ViewMode, so a
// call can appear over inbox/detail/compose and disappear without losing state.
bool callActive = false;
String callId;
String callTitle;
String callText;

// Missed-call overlay is independent from the live-call overlay and from
// ViewMode. It also creates a non-replyable inbox item so the event remains
// visible after the temporary overlay disappears.
bool missedCallActive = false;
String missedCallTitle;
String missedCallText;
uint32_t missedCallUntilMs = 0;
static const uint32_t MISSED_CALL_OVERLAY_MS = 10UL * 1000UL;

// Screen power management copied from the v1.6 fix. Only the backlight is off;
// BLE and the inbox keep running. Keyboard is sampled exactly once per event.
static const uint32_t SCREEN_TIMEOUT_MS = 60UL * 1000UL;
static const uint8_t SCREEN_BRIGHTNESS = 90;
bool screenAwake = true;
bool consumeWakeKeyUntilRelease = false;
uint32_t lastUserActivityMs = 0;

// Battery indicator: Cardputer / Cardputer ADV official Power API returns 0..100 %.
// Cache it so we do not poll the power subsystem on every UI redraw.
static const uint32_t BATTERY_REFRESH_MS = 15UL * 1000UL;
int batteryPercent = -1;
uint32_t lastBatteryReadMs = 0;

void updateBatteryPercent(bool force) {
  uint32_t now = millis();
  if (!force && (uint32_t)(now - lastBatteryReadMs) < BATTERY_REFRESH_MS) return;
  lastBatteryReadMs = now;
  int level = M5Cardputer.Power.getBatteryLevel();
  if (level < 0 || level > 100) level = -1;
  if (level != batteryPercent) {
    batteryPercent = level;
    uiDirty = true;
  }
}

void wakeScreen() {
  lastUserActivityMs = millis();
  if (!screenAwake) {
    screenAwake = true;
    M5Cardputer.Display.setBrightness(SCREEN_BRIGHTNESS);
    uiDirty = true;
  }
}

void sleepScreen() {
  if (!screenAwake) return;
  M5Cardputer.Display.setBrightness(0);
  screenAwake = false;
}

// ---------- UTF-8 helpers ----------
// M5GFX's tiny default font is ASCII-oriented. To keep the v1.6 display stable,
// v1.7 renders ASCII with the same font and composes the common Czech/Portuguese
// accents using tiny primitives above/below the base letter. Unknown codepoints
// fall back to '?'. This avoids replacing the display/font stack.
uint32_t nextCodepoint(const String &s, size_t &i) {
  if (i >= s.length()) return 0;
  uint8_t c = (uint8_t)s[i++];
  if (c < 0x80) return c;
  if ((c & 0xE0) == 0xC0 && i < s.length()) {
    uint8_t c2 = (uint8_t)s[i++];
    return ((c & 0x1F) << 6) | (c2 & 0x3F);
  }
  if ((c & 0xF0) == 0xE0 && i + 1 < s.length()) {
    uint8_t c2 = (uint8_t)s[i++], c3 = (uint8_t)s[i++];
    return ((c & 0x0F) << 12) | ((c2 & 0x3F) << 6) | (c3 & 0x3F);
  }
  if ((c & 0xF8) == 0xF0 && i + 2 < s.length()) {
    i += 3; // unsupported 4-byte glyph (typically emoji) => '?'
    return '?';
  }
  return '?';
}

int utf8Length(const String &s) {
  int n = 0; size_t i = 0;
  while (i < s.length()) { nextCodepoint(s, i); ++n; }
  return n;
}

String utf8Slice(const String &s, int startCp, int countCp) {
  if (countCp <= 0) return "";
  size_t i = 0, byteStart = 0, byteEnd = s.length();
  int cp = 0;
  while (i < s.length() && cp < startCp) { nextCodepoint(s, i); cp++; }
  byteStart = i;
  while (i < s.length() && cp < startCp + countCp) { nextCodepoint(s, i); cp++; }
  byteEnd = i;
  return s.substring(byteStart, byteEnd);
}

String crop(const String &s, int maxChars) {
  if (maxChars < 4 || utf8Length(s) <= maxChars) return s;
  return utf8Slice(s, 0, maxChars - 3) + "...";
}

bool latinMap(uint32_t cp, char &base, AccentType &accent) {
  accent = ACC_NONE;
  switch (cp) {
    // Portuguese + common Latin-1
    case 0x00E1: base='a'; accent=ACC_ACUTE; return true; case 0x00C1: base='A'; accent=ACC_ACUTE; return true;
    case 0x00E0: base='a'; accent=ACC_GRAVE; return true; case 0x00C0: base='A'; accent=ACC_GRAVE; return true;
    case 0x00E2: base='a'; accent=ACC_CIRC; return true; case 0x00C2: base='A'; accent=ACC_CIRC; return true;
    case 0x00E3: base='a'; accent=ACC_TILDE; return true; case 0x00C3: base='A'; accent=ACC_TILDE; return true;
    case 0x00E9: base='e'; accent=ACC_ACUTE; return true; case 0x00C9: base='E'; accent=ACC_ACUTE; return true;
    case 0x00EA: base='e'; accent=ACC_CIRC; return true; case 0x00CA: base='E'; accent=ACC_CIRC; return true;
    case 0x00ED: base='i'; accent=ACC_ACUTE; return true; case 0x00CD: base='I'; accent=ACC_ACUTE; return true;
    case 0x00F3: base='o'; accent=ACC_ACUTE; return true; case 0x00D3: base='O'; accent=ACC_ACUTE; return true;
    case 0x00F4: base='o'; accent=ACC_CIRC; return true; case 0x00D4: base='O'; accent=ACC_CIRC; return true;
    case 0x00F5: base='o'; accent=ACC_TILDE; return true; case 0x00D5: base='O'; accent=ACC_TILDE; return true;
    case 0x00FA: base='u'; accent=ACC_ACUTE; return true; case 0x00DA: base='U'; accent=ACC_ACUTE; return true;
    case 0x00E7: base='c'; accent=ACC_CEDILLA; return true; case 0x00C7: base='C'; accent=ACC_CEDILLA; return true;
    // Czech Latin Extended-A
    case 0x010D: base='c'; accent=ACC_CARON; return true; case 0x010C: base='C'; accent=ACC_CARON; return true;
    case 0x010F: base='d'; accent=ACC_CARON; return true; case 0x010E: base='D'; accent=ACC_CARON; return true;
    case 0x011B: base='e'; accent=ACC_CARON; return true; case 0x011A: base='E'; accent=ACC_CARON; return true;
    case 0x0148: base='n'; accent=ACC_CARON; return true; case 0x0147: base='N'; accent=ACC_CARON; return true;
    case 0x0159: base='r'; accent=ACC_CARON; return true; case 0x0158: base='R'; accent=ACC_CARON; return true;
    case 0x0161: base='s'; accent=ACC_CARON; return true; case 0x0160: base='S'; accent=ACC_CARON; return true;
    case 0x0165: base='t'; accent=ACC_CARON; return true; case 0x0164: base='T'; accent=ACC_CARON; return true;
    case 0x016F: base='u'; accent=ACC_RING; return true; case 0x016E: base='U'; accent=ACC_RING; return true;
    case 0x00FD: base='y'; accent=ACC_ACUTE; return true; case 0x00DD: base='Y'; accent=ACC_ACUTE; return true;
    case 0x017E: base='z'; accent=ACC_CARON; return true; case 0x017D: base='Z'; accent=ACC_CARON; return true;
    default: return false;
  }
}

void drawAccent(int x, int y, AccentType accent, uint16_t color) {
  switch (accent) {
    case ACC_ACUTE: M5Cardputer.Display.drawLine(x+3,y+1,x+4,y,color); break;
    case ACC_GRAVE: M5Cardputer.Display.drawLine(x+1,y,x+2,y+1,color); break;
    case ACC_CARON: M5Cardputer.Display.drawPixel(x+1,y,color); M5Cardputer.Display.drawPixel(x+2,y+1,color); M5Cardputer.Display.drawPixel(x+3,y,color); break;
    case ACC_CIRC: M5Cardputer.Display.drawPixel(x+1,y+1,color); M5Cardputer.Display.drawPixel(x+2,y,color); M5Cardputer.Display.drawPixel(x+3,y+1,color); break;
    case ACC_TILDE: M5Cardputer.Display.drawPixel(x+1,y+1,color); M5Cardputer.Display.drawPixel(x+2,y,color); M5Cardputer.Display.drawPixel(x+3,y,color); M5Cardputer.Display.drawPixel(x+4,y+1,color); break;
    case ACC_RING: M5Cardputer.Display.drawCircle(x+2,y+1,1,color); break;
    case ACC_CEDILLA: M5Cardputer.Display.drawPixel(x+2,y+10,color); M5Cardputer.Display.drawPixel(x+3,y+11,color); break;
    default: break;
  }
}

void drawUtf8String(const String &text, int x, int y, uint16_t color=TFT_WHITE, uint16_t bg=TFT_BLACK, int maxChars=1000) {
  M5Cardputer.Display.setTextColor(color, bg);
  size_t i = 0; int col = 0;
  while (i < text.length() && col < maxChars) {
    uint32_t cp = nextCodepoint(text, i);
    char base = '?'; AccentType accent = ACC_NONE;
    if (cp >= 32 && cp < 127) base = (char)cp;
    else latinMap(cp, base, accent);
    M5Cardputer.Display.drawString(String(base), x + col*6, y + 2);
    if (accent != ACC_NONE) drawAccent(x + col*6, y, accent, color);
    col++;
  }
}

void drawWrapped(const String &text, int x, int y, int maxChars, int maxLines, uint16_t color = TFT_WHITE) {
  String remaining = text;
  remaining.replace("\n", " ");
  remaining.trim();
  for (int line = 0; line < maxLines && remaining.length(); ++line) {
    int len = utf8Length(remaining);
    String part;
    if (len <= maxChars) {
      part = remaining; remaining = "";
    } else {
      part = utf8Slice(remaining, 0, maxChars);
      int space = part.lastIndexOf(' ');
      int take = maxChars;
      if (space > maxChars/2) {
        // ASCII space byte index equals a safe cut point; count CPs before it.
        take = utf8Length(part.substring(0, space));
        part = utf8Slice(remaining, 0, take);
      }
      remaining = utf8Slice(remaining, take, utf8Length(remaining)-take);
      remaining.trim();
    }
    if (line == maxLines-1 && remaining.length()) part = crop(part, maxChars-3) + "...";
    drawUtf8String(part, x, y + line*12, color, TFT_BLACK, maxChars);
  }
}

// ---------- BLE ----------
void queueIncoming(const String &chunk) {
  xSemaphoreTake(lineMutex, portMAX_DELAY);
  rxBuffer += chunk;
  int nl;
  while ((nl = rxBuffer.indexOf('\n')) >= 0) {
    String line = rxBuffer.substring(0, nl);
    rxBuffer.remove(0, nl + 1);
    if (line.length()) rxLines.push(line);
  }
  xSemaphoreGive(lineMutex);
}

class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *server) override {
    bleConnected = true; bridgeReady = false;
    statusMessage = "BLE connected; handshaking..."; uiDirty = true;
  }
  void onDisconnect(BLEServer *server) override {
    bleConnected = false; bridgeReady = false;
    statusMessage = "Android disconnected; waiting..."; uiDirty = true;
    delay(80); if (advertising) advertising->start();
  }
};

class RxCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *characteristic) override {
    String chunk = characteristic->getValue(); if (chunk.length()) queueIncoming(chunk);
  }
};

void sendLine(const String &line) {
  if (!bleConnected || txCharacteristic == nullptr) return;
  String payload = line; if (!payload.endsWith("\n")) payload += "\n";
  const size_t CHUNK = 18;
  for (size_t offset=0; offset<payload.length(); offset+=CHUNK) {
    size_t n = min(CHUNK, payload.length()-offset);
    txCharacteristic->setValue((uint8_t*)(payload.c_str()+offset), n);
    txCharacteristic->notify(); delay(25);
  }
}

void setupBLE() {
  BLEDevice::init("CardPager");
  BLEServer *server = BLEDevice::createServer(); server->setCallbacks(new ServerCallbacks());
  BLEService *service = server->createService(SERVICE_UUID);
  txCharacteristic = service->createCharacteristic(TX_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  txCharacteristic->addDescriptor(new BLE2902());
  BLECharacteristic *rxCharacteristic = service->createCharacteristic(RX_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  rxCharacteristic->setCallbacks(new RxCallbacks());
  service->start(); advertising = server->getAdvertising(); advertising->addServiceUUID(SERVICE_UUID); advertising->setScanResponse(true); advertising->start();
}

// ---------- Inbox/history ----------
int findConversation(const String &id, const String &title) {
  for (int i=0;i<inboxCount;++i) if (!id.isEmpty() && inbox[i].id==id) return i;
  for (int i=0;i<inboxCount;++i) if (!title.isEmpty() && inbox[i].title==title) return i;
  return -1;
}

void moveConversationToFront(int index) {
  if (index<=0 || index>=inboxCount) return;
  Conversation c=inbox[index]; for (int i=index;i>0;--i) inbox[i]=inbox[i-1]; inbox[0]=c;
}

bool historyHasId(const Conversation &c, const String &mid) {
  if (mid.isEmpty()) return false;
  for (int i=0;i<c.historyCount;++i) if (c.historyId[i]==mid) return true;
  return false;
}

bool appendHistory(Conversation &c, const String &text, const String &mid) {
  if (historyHasId(c, mid)) return false;
  if (mid.isEmpty() && c.historyCount && c.history[c.historyCount-1]==text) return false;
  if (c.historyCount < MAX_HISTORY) {
    c.history[c.historyCount]=text; c.historyId[c.historyCount]=mid; c.historyCount++;
  } else {
    for (int i=1;i<MAX_HISTORY;++i) { c.history[i-1]=c.history[i]; c.historyId[i-1]=c.historyId[i]; }
    c.history[MAX_HISTORY-1]=text; c.historyId[MAX_HISTORY-1]=mid;
  }
  return true;
}

void upsertConversation(const String &id, const String &title, const String &text, bool replyable, const String &mid) {
  wakeScreen();
  String viewedTitle = (viewMode==VIEW_DETAIL && selected>=0 && selected<inboxCount) ? inbox[selected].title : "";
  int idx=findConversation(id,title);
  bool isNewMessage=false;
  if (idx>=0) {
    Conversation c=inbox[idx]; c.id=id; c.title=title.length()?title:c.title; c.text=text; c.replyable=replyable; c.answered=false; c.seq=++seqCounter;
    isNewMessage=appendHistory(c,text,mid);
    if (isNewMessage) c.unread=(c.unread<999)?c.unread+1:999;
    inbox[idx]=c; moveConversationToFront(idx);
  } else {
    if (inboxCount<MAX_CONVERSATIONS) inboxCount++;
    for (int i=inboxCount-1;i>0;--i) inbox[i]=inbox[i-1];
    inbox[0]=Conversation(); inbox[0].id=id; inbox[0].title=title.length()?title:"WhatsApp"; inbox[0].text=text; inbox[0].replyable=replyable; inbox[0].unread=1; inbox[0].seq=++seqCounter;
    appendHistory(inbox[0],text,mid); isNewMessage=true;
  }
  if (viewMode==VIEW_INBOX) selected=0;
  else if (!viewedTitle.isEmpty()) { int keep=findConversation("",viewedTitle); if (keep>=0) selected=keep; }
  if (isNewMessage) { detailHistoryOffset=0; statusMessage="New message received"; }
  uiDirty=true;
}

void dismissSelectedConversation() {
  if (selected<0 || selected>=inboxCount) return;
  for (int i=selected;i<inboxCount-1;++i) inbox[i]=inbox[i+1];
  if (inboxCount>0) inboxCount--;
  if (inboxCount==0) selected=0; else if (selected>=inboxCount) selected=inboxCount-1;
  viewMode=VIEW_INBOX; replyBuffer=""; detailHistoryOffset=0;
  statusMessage="Dismissed locally - no reply sent"; uiDirty=true;
}

void selectNext(){ if(inboxCount){ selected=(selected+1)%inboxCount; uiDirty=true; } }
void selectPrev(){ if(inboxCount){ selected=(selected-1+inboxCount)%inboxCount; uiDirty=true; } }

void sendReplyForSelected(const String &text) {
  if (selected<0 || selected>=inboxCount) return;
  Conversation &c=inbox[selected];
  if (!c.replyable || c.id.isEmpty()) { statusMessage="No Reply action for this conversation"; uiDirty=true; return; }
  StaticJsonDocument<768> doc; doc["type"]="reply"; doc["id"]=c.id; doc["text"]=text;
  String out; serializeJson(doc,out); sendLine(out);
  c.unread=0; c.answered=true; statusMessage="Reply sent to Android"; viewMode=VIEW_DETAIL; replyBuffer=""; uiDirty=true;
}

void sendMedia(const char *cmd) {
  StaticJsonDocument<160> doc; doc["type"]="media"; doc["cmd"]=cmd; String out; serializeJson(doc,out); sendLine(out);
  statusMessage=String("Media: ")+cmd; uiDirty=true;
}

// ---------- New Message ----------
void requestContacts() {
  contactCount=0; contactSelected=0; contactsLoading=true; viewMode=VIEW_CONTACTS;
  StaticJsonDocument<128> doc; doc["type"]="contacts_request"; String out; serializeJson(doc,out); sendLine(out);
  statusMessage="Loading Android contacts..."; uiDirty=true;
}

void sendNewMessageForContact(const String &text) {
  if (contactSelected<0 || contactSelected>=contactCount) return;
  StaticJsonDocument<1024> doc; doc["type"]="new_message"; doc["name"]=contacts[contactSelected].name; doc["phone"]=contacts[contactSelected].phone; doc["text"]=text;
  String out; serializeJson(doc,out); sendLine(out);
  statusMessage="Prepared on Android - confirm Send there"; viewMode=VIEW_CONTACTS; replyBuffer=""; uiDirty=true;
}

// ---------- Incoming protocol ----------
void processLine(const String &line) {
  StaticJsonDocument<2304> doc; DeserializationError err=deserializeJson(doc,line);
  if (err) { statusMessage="Bad packet from Android"; uiDirty=true; return; }
  const char *type=doc["type"]|"";
  if (!strcmp(type,"bridge")) {
    bridgeReady=true; statusMessage="Bridge ready - waiting for notifications";
    StaticJsonDocument<160> ack; ack["type"]="ack"; ack["what"]="bridge"; String out; serializeJson(ack,out); sendLine(out); uiDirty=true;
  } else if (!strcmp(type,"notification")) {
    String id=String((const char*)(doc["id"]|"")); String title=String((const char*)(doc["title"]|"WhatsApp")); String text=String((const char*)(doc["text"]|"")); String mid=String((const char*)(doc["mid"]|"")); bool replyable=doc["reply"]|false;
    if (id=="bridge-ready") { bridgeReady=true; statusMessage="Bridge ready - waiting for notifications"; uiDirty=true; return; }
    upsertConversation(id,title,text,replyable,mid);
  } else if (!strcmp(type,"call")) {
    callId=String((const char*)(doc["id"]|""));
    callTitle=String((const char*)(doc["title"]|"Incoming call"));
    callText=String((const char*)(doc["text"]|""));
    callActive=true; missedCallActive=false; wakeScreen(); statusMessage="Incoming call"; uiDirty=true;
  } else if (!strcmp(type,"missed_call")) {
    String id=String((const char*)(doc["id"]|""));
    missedCallTitle=String((const char*)(doc["title"]|"Missed call"));
    missedCallText=String((const char*)(doc["text"]|""));
    String mid=String((const char*)(doc["mid"]|""));
    String inboxTitle=String("MISSED: ")+missedCallTitle;
    String inboxText=missedCallText.length()?missedCallText:String("Missed call");
    upsertConversation(String("missed:")+id,inboxTitle,inboxText,false,mid);
    missedCallActive=true; missedCallUntilMs=millis()+MISSED_CALL_OVERLAY_MS;
    wakeScreen(); statusMessage="Missed call"; uiDirty=true;
  } else if (!strcmp(type,"call_end")) {
    String endedId=String((const char*)(doc["id"]|""));
    if (callActive && (endedId.isEmpty() || callId.isEmpty() || endedId==callId)) {
      callActive=false; callId=""; callTitle=""; callText=""; statusMessage="Call ended"; uiDirty=true;
    }
  } else if (!strcmp(type,"contact")) {
    if (contactCount<MAX_CONTACTS) { contacts[contactCount].name=String((const char*)(doc["name"]|"")); contacts[contactCount].phone=String((const char*)(doc["phone"]|"")); contactCount++; }
    uiDirty=true;
  } else if (!strcmp(type,"contacts_done")) {
    contactsLoading=false; statusMessage=contactCount?"Choose contact":"No contacts - allow Contacts in companion"; uiDirty=true;
  } else if (!strcmp(type,"status")) {
    statusMessage=String((const char*)(doc["text"]|"")); uiDirty=true;
  } else if (!strcmp(type,"clear")) {
    inboxCount=0; selected=0; viewMode=VIEW_INBOX; replyBuffer=""; statusMessage="Inbox cleared by Android"; uiDirty=true;
  }
}

// ---------- UI ----------
void drawHeader(const char *name) {
  M5Cardputer.Display.fillRect(0,0,240,15,TFT_DARKGREY);
  drawUtf8String(String(name),4,1,TFT_WHITE,TFT_DARKGREY,24);
  String bs=bleConnected?(bridgeReady?"BLE OK":"BLE..."):"BLE WAIT";
  drawUtf8String(bs,151,1,bleConnected?TFT_GREEN:TFT_ORANGE,TFT_DARKGREY,9);
  String bat = batteryPercent >= 0 ? String(batteryPercent) + "%" : "--%";
  drawUtf8String(bat,214,1,TFT_WHITE,TFT_DARKGREY,4);
}

void drawCall() {
  drawHeader("INCOMING CALL");
  drawUtf8String("PHONE CALL",4,22,TFT_GREEN,TFT_BLACK,24);
  M5Cardputer.Display.drawFastHLine(4,36,232,TFT_DARKGREY);
  drawUtf8String(crop(callTitle.length()?callTitle:"Unknown caller",34),4,44,TFT_CYAN,TFT_BLACK,34);
  if (callText.length()) drawWrapped(callText,4,66,38,3,TFT_WHITE);
  else drawUtf8String("Incoming call on Android",4,70,TFT_WHITE,TFT_BLACK,38);
  drawUtf8String("Use the tablet/phone to answer",4,109,TFT_YELLOW,TFT_BLACK,38);
  drawUtf8String("Returns automatically when call ends",4,121,TFT_DARKGREY,TFT_BLACK,40);
}

void drawMissedCall() {
  drawHeader("MISSED CALL");
  drawUtf8String("MISSED CALL",4,22,TFT_ORANGE,TFT_BLACK,24);
  M5Cardputer.Display.drawFastHLine(4,36,232,TFT_DARKGREY);
  drawUtf8String(crop(missedCallTitle.length()?missedCallTitle:"Unknown caller",34),4,44,TFT_CYAN,TFT_BLACK,34);
  if (missedCallText.length()) drawWrapped(missedCallText,4,66,38,3,TFT_WHITE);
  else drawUtf8String("Call was not answered",4,70,TFT_WHITE,TFT_BLACK,38);
  drawUtf8String("Saved in inbox - X can dismiss later",4,109,TFT_YELLOW,TFT_BLACK,40);
  drawUtf8String("Any key closes this notice",4,121,TFT_DARKGREY,TFT_BLACK,40);
}

void drawInbox() {
  drawHeader("CARDPAGER INBOX");
  if (!inboxCount) {
    drawUtf8String("No conversations yet",5,23,TFT_CYAN,TFT_BLACK,38);
    drawWrapped("Waiting for WhatsApp notifications from Android.",5,42,38,3,TFT_WHITE);
  } else {
    const int visible=3; int start=selected; if(start>inboxCount-visible) start=max(0,inboxCount-visible); if(selected<start) start=selected;
    for(int row=0;row<visible;++row){ int i=start+row; if(i>=inboxCount) break; Conversation &c=inbox[i]; int y=17+row*31; bool active=i==selected;
      if(active) M5Cardputer.Display.fillRect(0,y-1,240,29,TFT_DARKGREY); uint16_t bg=active?TFT_DARKGREY:TFT_BLACK;
      String marker=c.unread?"*":(c.answered?"=":" "); String line1=String(active?">":" ")+marker+" "+crop(c.title,25); if(c.historyCount>1) line1+=String(" (")+String(c.historyCount)+")";
      drawUtf8String(crop(line1,38),3,y,active?TFT_CYAN:TFT_WHITE,bg,38);
      drawUtf8String(String("    ")+crop(c.text,32),3,y+14,active?TFT_WHITE:TFT_LIGHTGREY,bg,38);
    }
  }
  M5Cardputer.Display.fillRect(0,110,240,25,TFT_BLACK); drawUtf8String(crop(statusMessage,38),3,109,TFT_YELLOW,TFT_BLACK,38);
  drawUtf8String("J/K move ENTER open X dismiss M new",3,121,TFT_DARKGREY,TFT_BLACK,40);
}

void drawDetail() {
  drawHeader("CONVERSATION");
  if(!inboxCount || selected>=inboxCount){ viewMode=VIEW_INBOX; drawInbox(); return; }
  Conversation &c=inbox[selected];
  drawUtf8String(crop(c.title,30),4,17,TFT_CYAN,TFT_BLACK,30);
  int count=c.historyCount; int window=3; int maxOffset=max(0,count-window); if(detailHistoryOffset>maxOffset) detailHistoryOffset=maxOffset;
  int start=max(0,count-window-detailHistoryOffset); int end=min(count,start+window);
  drawUtf8String(String(start+1)+"-"+String(end)+"/"+String(count),190,17,TFT_LIGHTGREY,TFT_BLACK,8);
  int y=31;
  for(int i=start;i<end;++i){
    drawUtf8String(String(i+1)+".",4,y,TFT_DARKGREY,TFT_BLACK,3);
    drawWrapped(c.history[i],22,y,35,2,TFT_WHITE); y+=25;
  }
  drawUtf8String(c.replyable?"ENTER reply":"Read only",4,105,c.replyable?TFT_GREEN:TFT_ORANGE,TFT_BLACK,18);
  drawUtf8String("J older K newer Q back X dismiss",4,121,TFT_DARKGREY,TFT_BLACK,40);
}

void drawCompose(const char *header, const String &target, bool isNew) {
  drawHeader(header);
  drawUtf8String(crop(target,36),4,17,TFT_CYAN,TFT_BLACK,36);
  M5Cardputer.Display.drawFastHLine(0,31,240,TFT_DARKGREY);
  String shown=replyBuffer; if(utf8Length(shown)>110) shown="..."+utf8Slice(shown,utf8Length(shown)-107,107);
  drawWrapped("> "+shown,4,39,38,5,TFT_WHITE);
  drawUtf8String(isNew?"ENTER prepare WhatsApp":"ENTER send reply",4,108,TFT_YELLOW,TFT_BLACK,30);
  drawUtf8String("Backspace edits. Empty ENTER cancels.",4,121,TFT_DARKGREY,TFT_BLACK,40);
}

void drawContacts() {
  drawHeader("NEW WHATSAPP");
  if(contactsLoading && !contactCount) drawUtf8String("Loading contacts...",5,24,TFT_CYAN,TFT_BLACK,38);
  else if(!contactCount) drawWrapped("No contacts. Open companion once and allow Contacts.",5,23,38,4,TFT_ORANGE);
  else {
    const int visible=5; int start=contactSelected; if(start>contactCount-visible) start=max(0,contactCount-visible);
    for(int row=0;row<visible;++row){ int i=start+row; if(i>=contactCount) break; int y=18+row*18; bool active=i==contactSelected; if(active) M5Cardputer.Display.fillRect(0,y-1,240,17,TFT_DARKGREY);
      drawUtf8String(String(active?"> ":"  ")+crop(contacts[i].name,34),4,y,active?TFT_CYAN:TFT_WHITE,active?TFT_DARKGREY:TFT_BLACK,38);
    }
  }
  drawUtf8String(crop(statusMessage,38),4,109,TFT_YELLOW,TFT_BLACK,38);
  drawUtf8String("J/K move ENTER compose Q back",4,121,TFT_DARKGREY,TFT_BLACK,40);
}

void drawUI() {
  M5Cardputer.Display.fillScreen(TFT_BLACK); M5Cardputer.Display.setTextFont(1); M5Cardputer.Display.setTextSize(1);
  if(callActive) { drawCall(); return; }
  if(missedCallActive) { drawMissedCall(); return; }
  if(viewMode==VIEW_INBOX) drawInbox();
  else if(viewMode==VIEW_DETAIL) drawDetail();
  else if(viewMode==VIEW_REPLY) drawCompose("REPLY",inboxCount?inbox[selected].title:"",false);
  else if(viewMode==VIEW_CONTACTS) drawContacts();
  else drawCompose("NEW MESSAGE",contactCount?contacts[contactSelected].name:"",true);
}

// ---------- Keyboard ----------
void handleKeyboardState(const Keyboard_Class::KeysState &state) {
  // Call overlays are informational only. Do not let key presses accidentally
  // act on the hidden inbox/compose screen underneath them.
  if(callActive) { uiDirty=true; return; }
  if(missedCallActive) { missedCallActive=false; uiDirty=true; return; }
  if(viewMode==VIEW_REPLY || viewMode==VIEW_NEW_COMPOSE){
    for(auto c:state.word) if(replyBuffer.length()<400) replyBuffer+=c;
    if(state.del && replyBuffer.length()) replyBuffer.remove(replyBuffer.length()-1);
    if(state.enter){ String text=replyBuffer; text.trim(); if(text.isEmpty()){ viewMode=(viewMode==VIEW_REPLY)?VIEW_DETAIL:VIEW_CONTACTS; statusMessage="Compose cancelled"; replyBuffer=""; }
      else if(viewMode==VIEW_REPLY) sendReplyForSelected(text); else sendNewMessageForContact(text); }
    uiDirty=true; return;
  }

  for(auto c:state.word){
    if(viewMode==VIEW_INBOX){
      if(c=='j'||c=='J') selectNext(); else if(c=='k'||c=='K') selectPrev(); else if(c=='x'||c=='X') dismissSelectedConversation();
      else if(c=='p'||c=='P') sendMedia("playpause"); else if(c=='n'||c=='N') sendMedia("next"); else if(c=='b'||c=='B') sendMedia("prev"); else if(c=='m'||c=='M') requestContacts();
    } else if(viewMode==VIEW_DETAIL){
      Conversation &cv=inbox[selected]; int maxOffset=max(0,(int)cv.historyCount-3);
      if(c=='j'||c=='J'){ if(detailHistoryOffset<maxOffset) detailHistoryOffset++; uiDirty=true; }
      else if(c=='k'||c=='K'){ if(detailHistoryOffset>0) detailHistoryOffset--; uiDirty=true; }
      else if(c=='q'||c=='Q'){ viewMode=VIEW_INBOX; detailHistoryOffset=0; uiDirty=true; }
      else if(c=='x'||c=='X') dismissSelectedConversation();
    } else if(viewMode==VIEW_CONTACTS){
      if(c=='j'||c=='J'){ if(contactCount) contactSelected=(contactSelected+1)%contactCount; uiDirty=true; }
      else if(c=='k'||c=='K'){ if(contactCount) contactSelected=(contactSelected-1+contactCount)%contactCount; uiDirty=true; }
      else if(c=='q'||c=='Q'){ viewMode=VIEW_INBOX; uiDirty=true; }
    }
  }

  if(state.enter){
    if(viewMode==VIEW_INBOX && inboxCount){ viewMode=VIEW_DETAIL; inbox[selected].unread=0; detailHistoryOffset=0; statusMessage=inbox[selected].replyable?"ENTER replies; J/K scroll history":"J/K scroll history"; }
    else if(viewMode==VIEW_DETAIL){ if(inboxCount && inbox[selected].replyable){ viewMode=VIEW_REPLY; replyBuffer=""; statusMessage="Type reply"; } else statusMessage="No Reply action available"; }
    else if(viewMode==VIEW_CONTACTS && contactCount){ viewMode=VIEW_NEW_COMPOSE; replyBuffer=""; statusMessage="Type message; Android will open WhatsApp"; }
    uiDirty=true;
  }
}

void setup(){
  auto cfg=M5.config(); M5Cardputer.begin(cfg,true); M5Cardputer.Display.setRotation(1); M5Cardputer.Display.setBrightness(SCREEN_BRIGHTNESS);
  lastUserActivityMs=millis(); lineMutex=xSemaphoreCreateMutex(); setupBLE(); updateBatteryPercent(true); drawUI();
}

void loop(){
  M5Cardputer.update();
  updateBatteryPercent(false);
  if(M5Cardputer.Keyboard.isChange()){
    if(M5Cardputer.Keyboard.isPressed()){
      Keyboard_Class::KeysState state=M5Cardputer.Keyboard.keysState(); lastUserActivityMs=millis();
      if(!screenAwake){ wakeScreen(); consumeWakeKeyUntilRelease=true; }
      else if(!consumeWakeKeyUntilRelease) handleKeyboardState(state);
    } else consumeWakeKeyUntilRelease=false;
  }

  while(true){ String line; bool have=false; xSemaphoreTake(lineMutex,portMAX_DELAY); if(!rxLines.empty()){ line=rxLines.front(); rxLines.pop(); have=true; } xSemaphoreGive(lineMutex); if(!have) break; processLine(line); }
  if(missedCallActive && (int32_t)(millis()-missedCallUntilMs)>=0) { missedCallActive=false; uiDirty=true; }
  if(uiDirty){ uiDirty=false; drawUI(); }
  if(screenAwake && (uint32_t)(millis()-lastUserActivityMs)>=SCREEN_TIMEOUT_MS) sleepScreen();
  delay(10);
}
