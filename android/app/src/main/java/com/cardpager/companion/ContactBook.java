package com.cardpager.companion;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ContactBook {
    private ContactBook() {}

    public static final class Item {
        public final String name;
        public final String phone;
        Item(String name, String phone) { this.name = name; this.phone = phone; }
    }

    public static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    public static List<Item> load(Context context, int max) {
        List<Item> out = new ArrayList<>();
        if (!hasPermission(context)) return out;
        Set<String> seen = new HashSet<>();
        String[] projection = {
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
        };
        try (Cursor c = context.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection, null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")) {
            if (c == null) return out;
            int nameCol = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
            int numCol = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
            while (c.moveToNext() && out.size() < max) {
                String name = nameCol >= 0 ? c.getString(nameCol) : "";
                String phone = numCol >= 0 ? c.getString(numCol) : "";
                if (name == null) name = "";
                if (phone == null) phone = "";
                phone = normalize(phone);
                if (phone.isEmpty()) continue;
                String key = name + "\n" + phone;
                if (!seen.add(key)) continue;
                out.add(new Item(name.isEmpty() ? phone : name, phone));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static String normalize(String raw) {
        if (raw == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (Character.isDigit(ch)) b.append(ch);
        }
        return b.toString();
    }
}
