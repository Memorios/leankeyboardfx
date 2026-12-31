package com.EdS.LeanKeyboardF.ime;

import android.content.Context;
import android.util.Log;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Key layouts for a physical (hardware) keyboard, loaded from
 * assets/physical_layouts.txt. A layout maps the 47 character keys of an ANSI
 * keyboard ("slots") to the text they type with and without Shift (and with Alt).
 * Languages without a section in the file use the built-in US layout.
 */
final class PhysicalLayouts {
    static final int SLOTS = 47;
    private static final String ASSET = "physical_layouts.txt";
    private static final String TAG = "LbPhysLayouts";

    private static final int[] ROW_START = {0, 13, 26, 37};
    private static final int[] ROW_LEN = {13, 13, 11, 10};

    private static final int[] SLOT_KEYCODES = {
            KeyEvent.KEYCODE_GRAVE,
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8,
            KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_0,
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R,
            KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I,
            KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P,
            KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_BACKSLASH,
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_F,
            KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K,
            KeyEvent.KEYCODE_L,
            KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE,
            KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V,
            KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_M,
            KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_SLASH
    };

    private static final Map<Integer, Integer> KEY_TO_SLOT = new HashMap<>();

    static {
        for (int i = 0; i < SLOT_KEYCODES.length; i++) {
            KEY_TO_SLOT.put(SLOT_KEYCODES[i], i);
        }
    }

    static final class Layout {
        final String[] normal = new String[SLOTS];
        final String[] shifted = new String[SLOTS];
        final String[] alt = new String[SLOTS];
        /** Text typed by Shift+Space, or null for a normal space. */
        String spaceShifted;
    }

    private final Layout mUs;
    private final Map<String, Layout> mLayouts;

    PhysicalLayouts(Context context) {
        mUs = buildUs();

        Map<String, Layout> loaded = new HashMap<>();
        InputStream in = null;
        try {
            in = context.getAssets().open(ASSET);
            List<String> errors = new ArrayList<>();
            loaded = parse(in, errors);
            for (String error : errors) {
                Log.w(TAG, error);
            }
        } catch (IOException e) {
            Log.w(TAG, "Cannot read " + ASSET + ": " + e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
        mLayouts = loaded;
    }

    /** Slot (0..SLOTS-1) of a key code, or -1 if the key is not a character key. */
    static int slotOf(int keyCode) {
        Integer slot = KEY_TO_SLOT.get(keyCode);
        return slot == null ? -1 : slot;
    }

    /** Layout for a keyboard language code such as "ru"; the US layout if there is none. */
    Layout forLang(String langCode) {
        Layout layout = langCode == null ? null : mLayouts.get(langCode);
        return layout != null ? layout : mUs;
    }

    /** Text typed by a key, with the fallbacks described in the layout file. */
    String token(Layout layout, int slot, boolean shift) {
        String text = shift ? layout.shifted[slot] : layout.normal[slot];
        if (text == null && shift) {
            text = layout.normal[slot];
        }
        if (text == null) {
            text = shift ? mUs.shifted[slot] : mUs.normal[slot];
        }
        return text;
    }

    /** Text typed by the space bar (a different text can be set for Shift+Space). */
    String spaceToken(Layout layout, boolean shift) {
        return shift && layout.spaceShifted != null ? layout.spaceShifted : " ";
    }

    /** Text typed by a key together with Alt, or null if there is none. */
    String altToken(Layout layout, int slot) {
        String text = layout.alt[slot];
        return text != null ? text : mUs.alt[slot];
    }

    private static Layout buildUs() {
        String normal = "`1234567890-=" + "qwertyuiop[]\\" + "asdfghjkl;'" + "zxcvbnm,./";
        String shifted = "~!@#$%^&*()_+" + "QWERTYUIOP{}|" + "ASDFGHJKL:\"" + "ZXCVBNM<>?";
        Layout us = new Layout();
        for (int i = 0; i < SLOTS; i++) {
            us.normal[i] = String.valueOf(normal.charAt(i));
            us.shifted[i] = String.valueOf(shifted.charAt(i));
        }
        us.alt[slotOf(KeyEvent.KEYCODE_E)] = "\u20AC"; // euro
        us.alt[slotOf(KeyEvent.KEYCODE_L)] = "\u00A3"; // pound
        us.alt[slotOf(KeyEvent.KEYCODE_Y)] = "\u00A5"; // yen
        return us;
    }

    /**
     * Parses the layout file. Problems (wrong number of keys in a row, unknown
     * lines) are added to {@code errors} and the line is skipped.
     */
    static Map<String, Layout> parse(InputStream in, List<String> errors) throws IOException {
        Map<String, Layout> result = new HashMap<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        Layout current = null;
        String line;
        int lineNo = 0;
        while ((line = reader.readLine()) != null) {
            lineNo++;
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                current = new Layout();
                for (String code : line.substring(1, line.length() - 1).split(",")) {
                    result.put(code.trim(), current);
                }
                continue;
            }
            if (current != null && line.startsWith("sp:")) {
                String[] spaceTokens = line.substring(3).trim().split("\\s+");
                if (spaceTokens.length == 1 && !spaceTokens[0].isEmpty()) {
                    current.spaceShifted = decode(spaceTokens[0]);
                } else {
                    errors.add("line " + lineNo + ": sp: needs exactly one token");
                }
                continue;
            }
            if (current == null || line.length() < 4 || line.charAt(2) != ':') {
                errors.add("line " + lineNo + ": cannot read \"" + line + "\"");
                continue;
            }

            char layer = line.charAt(0);
            int row = line.charAt(1) - '1';
            String[] target;
            switch (layer) {
                case 'n':
                    target = current.normal;
                    break;
                case 's':
                    target = current.shifted;
                    break;
                case 'a':
                    target = current.alt;
                    break;
                default:
                    errors.add("line " + lineNo + ": unknown layer '" + layer + "'");
                    continue;
            }
            if (row < 0 || row >= ROW_LEN.length) {
                errors.add("line " + lineNo + ": unknown row");
                continue;
            }

            String[] tokens = line.substring(3).trim().split("\\s+");
            if (tokens.length != ROW_LEN[row]) {
                errors.add("line " + lineNo + ": expected " + ROW_LEN[row] + " keys but found " + tokens.length);
                continue;
            }
            for (int i = 0; i < tokens.length; i++) {
                target[ROW_START[row] + i] = decode(tokens[i]);
            }
        }
        return result;
    }

    private static String decode(String token) {
        if ("<>".equals(token)) {
            return null;
        }
        if (token.indexOf("\\u") < 0) {
            return token;
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < token.length()) {
            char c = token.charAt(i);
            if (c == '\\' && i + 6 <= token.length() && token.charAt(i + 1) == 'u') {
                try {
                    sb.append((char) Integer.parseInt(token.substring(i + 2, i + 6), 16));
                    i += 6;
                    continue;
                } catch (NumberFormatException ignored) {
                    // not an escape - keep the characters as they are
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }
}
