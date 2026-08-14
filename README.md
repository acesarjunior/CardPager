
# 📟 CardPager

### Stay reachable. Put the phone away.

**A mindful Android Bluetooth pager for the M5Stack Cardputer ADV.**

![Platform](https://img.shields.io/badge/platform-M5Stack%20Cardputer%20ADV-blue)
![Android](https://img.shields.io/badge/companion-Android-green)
![Connection](https://img.shields.io/badge/connection-Bluetooth%20LE-purple)
![Purpose](https://img.shields.io/badge/purpose-Digital%20Wellbeing-orange)
:::

------------------------------------------------------------------------

## 💡 What is CardPager?

**CardPager** turns the **M5Stack Cardputer ADV** into a modern
Bluetooth pager for Android.

Your phone or tablet can stay in your pocket, backpack or on a table
while the Cardputer shows the communication that may actually require
your attention.

``` text
Message arrives
      ↓
CardPager shows it
      ↓
Read
      ↓
Reply or dismiss
      ↓
Go back to your life
```

> **CardPager is not about putting more smartphone functionality on
> another screen.\
> It is about needing the smartphone less.**

------------------------------------------------------------------------

# 🧘 Why CardPager?

Checking one WhatsApp message can easily become:

``` text
WhatsApp
   ↓
Email
   ↓
News
   ↓
Instagram
   ↓
YouTube
   ↓
20 minutes disappeared
```

CardPager tries to reduce communication to three questions:

> **Who needs me?**\
> **What did they say?**\
> **Do I need to respond?**

Then put the device away.

------------------------------------------------------------------------

## ✨ Features

  Feature                 Description
  ----------------------- --------------------------------------
  📟 Notification pager   Android notifications on Cardputer
  💬 WhatsApp             Receive WhatsApp notifications
  ⌨️ Reply                Reply from the Cardputer keyboard
  📥 Inbox                Multiple conversations
  📜 History              Multiple messages per contact
  ❌ Dismiss              Ignore something without replying
  🔄 Auto reconnect       BLE reconnects automatically
  📞 Calls                Incoming-call notifications
  ☎️ Missed calls         Missed-call alerts and inbox entries
  🔋 Battery              Cardputer battery percentage
  🌙 Screen sleep         Display turns off after inactivity
  🔔 Wake                 New notifications wake the display
  🌍 UTF-8                Portuguese and Czech accents
  📇 Contacts             Optional Android contacts
  ✉️ New Message          Prepare a new WhatsApp conversation

------------------------------------------------------------------------

# 🏗️ How it works

CardPager has two parts:

``` text
┌─────────────────────────────┐
│     Android phone/tablet    │
│                             │
│  CardPager Companion APK    │
│  Notification Listener      │
│  Contacts                   │
│  BLE Bridge                 │
└──────────────┬──────────────┘
               │
          Bluetooth LE
               │
               ▼
┌─────────────────────────────┐
│    M5Stack Cardputer ADV    │
│                             │
│  CardPager Firmware         │
│  Inbox                      │
│  History                    │
│  Reply                      │
└─────────────────────────────┘
```

------------------------------------------------------------------------

# 📦 What you need

-   **M5Stack Cardputer ADV**
-   Android phone or tablet
-   Bluetooth
-   Ubuntu computer
-   microSD card formatted as **FAT32**
-   USB cable

------------------------------------------------------------------------

# 🚀 Quick Start

## 1. Download the project

``` bash
git clone YOUR_GITHUB_REPOSITORY_URL
cd cardpager
```

Or download the repository ZIP and extract it.

------------------------------------------------------------------------

# 🐧 Compile on Ubuntu

## 2. Install requirements

``` bash
sudo apt update
sudo apt install -y curl unzip openjdk-17-jdk
```

------------------------------------------------------------------------

## 3. Make the build scripts executable

``` bash
chmod +x BUILD_ALL_UBUNTU.sh
chmod +x cardputer/build_cardputer.sh
chmod +x android/build_android.sh
```

------------------------------------------------------------------------

## 4. Build CardPager

``` bash
./BUILD_ALL_UBUNTU.sh
```

The first build may take several minutes because Arduino and Android
dependencies need to be downloaded.

When compilation finishes you should have:

``` text
cardputer/out/CardPager-Cardputer-ADV-v1.8.1.bin

android/out/CardPager-Companion-v1.8.1.apk
```

------------------------------------------------------------------------

# 📱 Install the Android Companion

Copy:

``` text
CardPager-Companion-v1.8.1.apk
```

to your Android phone/tablet and install it.

Open **CardPager Companion** once.

Allow:

-   🔔 Notification Access
-   🔵 Bluetooth / Nearby Devices
-   📢 notifications for the CardPager service
-   📇 Contacts --- optional, only for New Message

> \[!TIP\] If your Android device aggressively stops background
> applications, set CardPager Companion battery usage to
> **Unrestricted** or **Allow background activity**.

------------------------------------------------------------------------

# 💾 Put CardPager on the SD card

Insert the Cardputer microSD card into Ubuntu.

Copy:

``` text
CardPager-Cardputer-ADV-v1.8.1.bin
```

to the SD card.

Safely eject it and put it back into the Cardputer ADV.

------------------------------------------------------------------------

# 🚀 Install using M5Launcher

Start **M5Launcher**.

Navigate to:

``` text
M5Launcher
    ↓
SD Card
    ↓
CardPager-Cardputer-ADV-v1.8.1.bin
    ↓
Install
    ↓
Run
```

Done. 🎉

> \[!TIP\] Keep the `.bin` on your SD card. This makes it easy to
> reinstall CardPager or switch between CardPager and other Cardputer
> firmware.

------------------------------------------------------------------------

# 🔵 First connection

Do this once:

1.  Install the Android Companion.
2.  Open it.
3.  Grant **Notification Access**.
4.  Grant Bluetooth permission.
5.  Start CardPager on the Cardputer.
6.  Start the bridge in the Android app.
7.  Wait until both devices show **Connected**.

After that, CardPager is designed to reconnect automatically whenever
the firmware becomes available again.

------------------------------------------------------------------------

# ⌨️ Controls

## 📥 Inbox

  Key       Action
  --------- --------------------------
  `J / K`   Select conversation
  `Enter`   Open
  `X`       Dismiss without replying
  `M`       New Message

------------------------------------------------------------------------

## 💬 Conversation

  Key       Action
  --------- -----------------
  `J / K`   Scroll messages
  `Enter`   Reply
  `Q`       Back
  `X`       Dismiss

------------------------------------------------------------------------

## ✍️ Writing

  Key           Action
  ------------- --------
  `Enter`       Send
  `Backspace`   Delete

------------------------------------------------------------------------

# ❌ Read without replying

This is an important CardPager feature.

Press:

``` text
X
```

and the conversation disappears from the Cardputer inbox.

**Nothing is sent to WhatsApp.**

If that person sends another message later, the conversation can appear
again.

------------------------------------------------------------------------

# 💬 Message history

CardPager groups messages by conversation.

Instead of:

``` text
Anna
Anna
Anna
John
Anna
```

you get:

``` text
Anna (4)
John (1)
```

Open the conversation and use:

``` text
J / K
```

to move through its recent messages.

------------------------------------------------------------------------

# 📞 Calls

When Android reports an incoming call, CardPager wakes the display and
shows the caller information.

Example:

``` text
INCOMING CALL

Anna

Incoming call
```

When the call ends, CardPager returns to the previous screen.

CardPager currently **does not answer or reject calls**.

------------------------------------------------------------------------

# ☎️ Missed Calls

If Android reports a missed call, CardPager:

-   wakes the screen;
-   displays **MISSED CALL**;
-   keeps the alert visible temporarily;
-   adds the missed call to the inbox.

------------------------------------------------------------------------

# ✉️ New Message

Press:

``` text
M
```

from the inbox.

Choose an Android contact using:

``` text
J / K
```

Press:

``` text
Enter
```

and compose the message.

For a completely new WhatsApp conversation, CardPager prepares/opens the
conversation on Android.

You confirm **Send** on the Android device.

> \[!NOTE\] Replies to compatible WhatsApp notifications can be sent
> directly from CardPager. Starting a completely new personal WhatsApp
> conversation requires Android confirmation.

------------------------------------------------------------------------

# 🌙 Screen Sleep

After about **60 seconds** without keyboard activity:

``` text
Display → OFF
BLE     → ON
Pager   → ON
```

CardPager continues receiving information.

A new notification wakes the display automatically.

------------------------------------------------------------------------

# 🔋 Battery

The top bar displays the Cardputer battery percentage:

``` text
CARDPAGER        BLE OK   87%
```

------------------------------------------------------------------------

# 🌍 UTF-8

CardPager supports common Portuguese and Czech characters.

### Portuguese

``` text
Você está chegando?
Não esqueça o pão.
```

### Czech

``` text
Přijdu později.
Ještě něco koupím.
```

Some emoji and unsupported writing systems may not render correctly
because the Cardputer uses a compact embedded font.

------------------------------------------------------------------------

# 🔄 Automatic reconnect

After initial setup:

``` text
CardPager disappears
        ↓
Android keeps the bridge alive
        ↓
CardPager becomes available
        ↓
Reconnect automatically
```

You normally should not need to keep reopening the Android companion.

------------------------------------------------------------------------

# 🔐 Privacy

CardPager can handle:

-   notification text;
-   contact names;
-   call notifications;
-   optional Android contacts.

Communication between the companion and Cardputer is intended to remain
local over **Bluetooth LE**.

> \[!CAUTION\] Never upload private messages, phone numbers, contact
> lists or sensitive logs to GitHub issues.

------------------------------------------------------------------------

# 🧠 What CardPager is NOT

CardPager is not:

-   a replacement WhatsApp client;
-   a WhatsApp protocol implementation;
-   a bulk messaging system;
-   a security bypass;
-   a tool for accessing another person's messages.

It is a companion interface for **your own Android device**.

------------------------------------------------------------------------

# 🛠 Troubleshooting

```{=html}
<details>
```
```{=html}
<summary>
```
`<strong>`{=html}Cardputer says Disconnected`</strong>`{=html}
```{=html}
</summary>
```
Check:

-   Bluetooth is enabled;
-   CardPager Companion has Bluetooth permission;
-   the Android companion is running;
-   CardPager firmware is currently running.

```{=html}
</details>
```
```{=html}
<details>
```
```{=html}
<summary>
```
`<strong>`{=html}Connected but WhatsApp messages do not
appear`</strong>`{=html}
```{=html}
</summary>
```
Check Android:

``` text
Settings
→ Notification Access
→ CardPager Companion
→ ON
```

```{=html}
</details>
```
```{=html}
<details>
```
```{=html}
<summary>
```
`<strong>`{=html}Auto reconnect stops working`</strong>`{=html}
```{=html}
</summary>
```
Set CardPager Companion battery/background usage to:

``` text
Unrestricted
```

or your Android manufacturer's equivalent.

```{=html}
</details>
```
```{=html}
<details>
```
```{=html}
<summary>
```
`<strong>`{=html}Contacts do not appear`</strong>`{=html}
```{=html}
</summary>
```
Grant the optional **Contacts** permission to CardPager Companion.

```{=html}
</details>
```
```{=html}
<details>
```
```{=html}
<summary>
```
`<strong>`{=html}The first Ubuntu build fails downloading
something`</strong>`{=html}
```{=html}
</summary>
```
Run:

``` bash
./BUILD_ALL_UBUNTU.sh
```

again.

The first build downloads Arduino and Android components, and temporary
network/CDN failures can interrupt the process.

```{=html}
</details>
```
```{=html}
<details>
```
```{=html}
<summary>
```
`<strong>`{=html}Java is missing`</strong>`{=html}
```{=html}
</summary>
```
Install Java 17:

``` bash
sudo apt install openjdk-17-jdk
```

```{=html}
</details>
```

------------------------------------------------------------------------

# 🧘 The idea behind CardPager

The goal is not to disconnect from people.

The goal is to disconnect **communication from the smartphone attention
loop**.

``` text
Someone needs you
       ↓
CardPager tells you
       ↓
You respond if necessary
       ↓
You return to your work,
family, walk, book,
conversation or surroundings.
```

> **Use technology deliberately, then return to the world around you.**

------------------------------------------------------------------------

# 🤝 Contributing

Ideas, bug reports and pull requests are welcome.

Useful reports include:

-   Cardputer model
-   CardPager firmware version
-   Android version
-   Android device
-   Companion version
-   steps to reproduce

Please remove all private information first.

------------------------------------------------------------------------

# ⚖️ Disclaimer

CardPager is an independent community project.

It is not affiliated with or endorsed by **M5Stack, Google, Android,
Meta or WhatsApp**.

All trademarks belong to their respective owners.

------------------------------------------------------------------------

# 📟 CardPager

### Stay reachable. Put the phone away.

**Read. Reply if needed. Return to life.**
:::
