package com.EdS.LeanKeyboardF.ime;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.SystemClock;
import android.text.InputType;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.Toast;

import com.EdS.LeanKeyboardF.utils.LeanKeyPreferences;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Makes an external (USB / Bluetooth) keyboard work properly on TVs whose input
 * stack does not apply Shift, Caps Lock or the keyboard layout:
 * <ul>
 * <li>tracks Shift, Ctrl, Alt and Caps Lock from the key events themselves, so it
 * works even when the system leaves them out of the events</li>
 * <li>types characters of the language selected on the on-screen keyboard
 * (see {@link PhysicalLayouts}), including Shift symbols and capitals</li>
 * <li>Ctrl+A/C/X/V/Z/Y, Ctrl+Backspace/Delete, Shift/Ctrl + arrows/Home/End</li>
 * <li>Alt+Shift / Ctrl+Shift switches the language, like on Windows</li>
 * <li>optionally hides the on-screen keyboard while typing on the hardware keyboard;
 * Up / Down on the remote bring it back</li>
 * </ul>
 */
class HardwareKeyHandler {
    /** Pause after the last typed key before Up / Down are taken as coming from the remote. */
    private static final long REMOTE_IDLE_MS = 2000;

    private final LeanbackImeService mService;
    private final PhysicalLayouts mLayouts;
    private final Set<Integer> mConsumed = new HashSet<>();
    private InputManager mInputManager;

    private boolean mShiftDown;
    private boolean mCtrlDown;
    private boolean mAltDown;
    private boolean mCapsOn;
    private boolean mSystemCapsSeen;
    private boolean mOtherKeySinceModifiers;
    private boolean mSwitchPending;
    private boolean mHardKeyboardPresent;
    private boolean mHiddenByTyping;
    private long mLastHwKeyAt;

    private final InputManager.InputDeviceListener mDeviceListener = new InputManager.InputDeviceListener() {
        @Override
        public void onInputDeviceAdded(int deviceId) {
            refreshKeyboardPresence();
        }

        @Override
        public void onInputDeviceRemoved(int deviceId) {
            refreshKeyboardPresence();
        }

        @Override
        public void onInputDeviceChanged(int deviceId) {
            refreshKeyboardPresence();
        }
    };

    HardwareKeyHandler(LeanbackImeService service) {
        mService = service;
        mLayouts = new PhysicalLayouts(service);
    }

    void start() {
        refreshKeyboardPresence();
        mInputManager = (InputManager) mService.getSystemService(Context.INPUT_SERVICE);
        if (mInputManager != null) {
            mInputManager.registerInputDeviceListener(mDeviceListener, null);
        }
    }

    void stop() {
        if (mInputManager != null) {
            mInputManager.unregisterInputDeviceListener(mDeviceListener);
            mInputManager = null;
        }
    }

    /** A new text field got the focus: forget modifiers whose key-up we may have missed. */
    void onStartInput(boolean restarting) {
        if (!restarting) {
            mShiftDown = false;
            mCtrlDown = false;
            mAltDown = false;
            mSwitchPending = false;
            mConsumed.clear();
        }
    }

    /** The on-screen keyboard is visible again. */
    void onInputViewStarted() {
        mHiddenByTyping = false;
    }

    // ------------------------------------------------------------------ keys

    boolean onKeyDown(int keyCode, KeyEvent event) {
        LeanKeyPreferences prefs = LeanKeyPreferences.instance(mService);
        if (!prefs.isHwKeysEnabled()) {
            return false;
        }

        if (isModifierKey(keyCode)) {
            if (event.getRepeatCount() == 0) {
                onModifierDown(keyCode, prefs);
            }
            return false;
        }

        mOtherKeySinceModifiers = true;
        mSwitchPending = false;

        InputConnection ic = mService.getCurrentInputConnection();
        EditorInfo info = mService.getCurrentInputEditorInfo();
        if (ic == null || info == null || info.inputType == InputType.TYPE_NULL) {
            return false;
        }

        // Up / Down on the remote bring back a keyboard that was hidden by typing. The TV may not
        // tell the remote from the keyboard, so Up / Down only count as the remote after a pause
        // since the last key typed on the keyboard (a keyboard's own arrows come right after typing).
        if (mHiddenByTyping && !mService.isInputViewShown()
                && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
                && !mShiftDown && !mCtrlDown && !mAltDown
                && SystemClock.uptimeMillis() - mLastHwKeyAt > REMOTE_IDLE_MS) {
            mHiddenByTyping = false;
            mService.showWindow(true);
            return consume(keyCode);
        }

        return handleKey(keyCode, event, ic, prefs, fromHardwareKeyboard(keyCode, event));
    }

    boolean onKeyUp(int keyCode, KeyEvent event) {
        if (!LeanKeyPreferences.instance(mService).isHwKeysEnabled()) {
            return false;
        }
        if (isModifierKey(keyCode)) {
            onModifierUp(keyCode);
            return false;
        }
        return mConsumed.remove(keyCode);
    }

    private boolean handleKey(int keyCode, KeyEvent event, InputConnection ic, LeanKeyPreferences prefs,
                              boolean fromKeyboard) {
        final boolean shift = mShiftDown;
        final boolean ctrl = mCtrlDown;
        final boolean alt = mAltDown;

        // Shift/Ctrl + arrows, Home, End...: send them again with the modifier,
        // because the system may have dropped it.
        if ((shift || ctrl) && !alt && isNavigationKey(keyCode)) {
            sendKey(ic, keyCode, metaState());
            return consume(keyCode);
        }

        if (alt) { // Alt or AltGr
            if (shift || !fromKeyboard) {
                return false; // Alt+Shift is the layout switch shortcut
            }
            int slot = PhysicalLayouts.slotOf(keyCode);
            String text = slot < 0 ? null : mLayouts.altToken(currentLayout(), slot);
            return text != null && typed(ic, text, keyCode, prefs);
        }

        if (ctrl) {
            return handleCtrl(keyCode, ic, prefs);
        }

        if (!fromKeyboard) {
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_SPACE) {
            return typed(ic, mLayouts.spaceToken(currentLayout(), shift), keyCode, prefs);
        }
        if (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
            sendKey(ic, keyCode, 0);
            hideAfterTyping(prefs);
            return consume(keyCode);
        }

        int slot = PhysicalLayouts.slotOf(keyCode);
        if (slot < 0) {
            return false;
        }
        PhysicalLayouts.Layout layout = currentLayout();
        String normal = mLayouts.token(layout, slot, false);
        String shifted = mLayouts.token(layout, slot, true);
        boolean useShifted = shift;
        if (isCasedLetter(normal, shifted)) {
            useShifted = shift ^ capsActive(event);
        }
        return typed(ic, useShifted ? shifted : normal, keyCode, prefs);
    }

    private boolean handleCtrl(int keyCode, InputConnection ic, LeanKeyPreferences prefs) {
        boolean ok;
        switch (keyCode) {
            case KeyEvent.KEYCODE_A:
                ok = ic.performContextMenuAction(android.R.id.selectAll);
                break;
            case KeyEvent.KEYCODE_C:
                ok = ic.performContextMenuAction(android.R.id.copy);
                break;
            case KeyEvent.KEYCODE_X:
                ok = ic.performContextMenuAction(android.R.id.cut);
                break;
            case KeyEvent.KEYCODE_V:
                ok = ic.performContextMenuAction(android.R.id.paste);
                break;
            case KeyEvent.KEYCODE_Z:
            case KeyEvent.KEYCODE_Y:
                sendKey(ic, keyCode, metaState());
                ok = true;
                break;
            case KeyEvent.KEYCODE_DEL:
                deleteWord(ic, true);
                ok = true;
                break;
            case KeyEvent.KEYCODE_FORWARD_DEL:
                deleteWord(ic, false);
                ok = true;
                break;
            default:
                return false;
        }
        if (!ok) {
            return false;
        }
        hideAfterTyping(prefs);
        return consume(keyCode);
    }

    private boolean typed(InputConnection ic, String text, int keyCode, LeanKeyPreferences prefs) {
        ic.commitText(text, 1);
        hideAfterTyping(prefs);
        return consume(keyCode);
    }

    private boolean consume(int keyCode) {
        mConsumed.add(keyCode);
        mLastHwKeyAt = SystemClock.uptimeMillis();
        return true;
    }

    private void hideAfterTyping(LeanKeyPreferences prefs) {
        if (prefs.isHwHideOnTyping() && mService.isInputViewShown()) {
            mHiddenByTyping = true;
            mService.hideWindow();
        }
    }

    // ------------------------------------------------------------- modifiers

    private void onModifierDown(int keyCode, LeanKeyPreferences prefs) {
        mLastHwKeyAt = SystemClock.uptimeMillis();
        if (keyCode == KeyEvent.KEYCODE_CAPS_LOCK) {
            mCapsOn = !mCapsOn;
            return;
        }

        boolean anyBefore = mShiftDown || mCtrlDown || mAltDown;
        switch (keyCode) {
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT:
                mShiftDown = true;
                break;
            case KeyEvent.KEYCODE_CTRL_LEFT:
            case KeyEvent.KEYCODE_CTRL_RIGHT:
                mCtrlDown = true;
                break;
            default:
                mAltDown = true;
                break;
        }
        if (!anyBefore) {
            mOtherKeySinceModifiers = false;
        }

        // Alt+Shift or Ctrl+Shift pressed together, with no other key in between.
        boolean combo = mShiftDown
                && ((mAltDown && prefs.isHwSwitchAltShift()) || (mCtrlDown && prefs.isHwSwitchCtrlShift()));
        mSwitchPending = combo && !mOtherKeySinceModifiers;
    }

    private void onModifierUp(int keyCode) {
        if (mSwitchPending) { // switch when the combination is released, like Windows
            mSwitchPending = false;
            switchLayout();
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT:
                mShiftDown = false;
                break;
            case KeyEvent.KEYCODE_CTRL_LEFT:
            case KeyEvent.KEYCODE_CTRL_RIGHT:
                mCtrlDown = false;
                break;
            case KeyEvent.KEYCODE_ALT_LEFT:
            case KeyEvent.KEYCODE_ALT_RIGHT:
                mAltDown = false;
                break;
            default:
                break;
        }
    }

    private void switchLayout() {
        LeanbackKeyboardController controller = mService.getKeyboardController();
        if (controller != null && controller.switchLanguageFromHardware()) {
            String name = controller.getCurrentLangName();
            if (name != null && !name.isEmpty()) {
                Toast.makeText(mService, name, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private boolean capsActive(KeyEvent event) {
        if (event.isCapsLockOn()) {
            mSystemCapsSeen = true;
            return true;
        }
        return !mSystemCapsSeen && mCapsOn;
    }

    private int metaState() {
        int meta = 0;
        if (mShiftDown) {
            meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        }
        if (mCtrlDown) {
            meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        }
        if (mAltDown) {
            meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        }
        return meta;
    }

    // --------------------------------------------------------------- helpers

    private PhysicalLayouts.Layout currentLayout() {
        String code = null;
        try {
            LeanbackKeyboardController controller = mService.getKeyboardController();
            if (controller != null) {
                code = controller.getCurrentLangCode();
            }
        } catch (RuntimeException ignored) {
            // keyboard not ready yet: use the default layout
        }
        return mLayouts.forLang(code);
    }

    /**
     * True if the key comes from a real keyboard and not from the remote. Some TVs report
     * every device with the id of the virtual keyboard, so letter keys (a remote never has
     * them) and the list of connected keyboards are used as well.
     */
    private boolean fromHardwareKeyboard(int keyCode, KeyEvent event) {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            return true;
        }
        InputDevice device = event.getDevice();
        if (device != null && !device.isVirtual()) {
            return device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC;
        }
        return mHardKeyboardPresent;
    }

    private void refreshKeyboardPresence() {
        boolean found = false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual()
                    && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                    && (device.getSources() & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD) {
                found = true;
                break;
            }
        }
        mHardKeyboardPresent = found;
    }

    private static boolean isModifierKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT:
            case KeyEvent.KEYCODE_CTRL_LEFT:
            case KeyEvent.KEYCODE_CTRL_RIGHT:
            case KeyEvent.KEYCODE_ALT_LEFT:
            case KeyEvent.KEYCODE_ALT_RIGHT:
            case KeyEvent.KEYCODE_CAPS_LOCK:
                return true;
            default:
                return false;
        }
    }

    private static boolean isNavigationKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_MOVE_HOME:
            case KeyEvent.KEYCODE_MOVE_END:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                return true;
            default:
                return false;
        }
    }

    /** Letters that have an upper case: Caps Lock works like Shift for these. */
    private static boolean isCasedLetter(String normal, String shifted) {
        if (normal == null || shifted == null || normal.isEmpty() || !Character.isLetter(normal.charAt(0))) {
            return false;
        }
        return !normal.equals(shifted) && normal.toUpperCase(Locale.ROOT).equals(shifted);
    }

    private static void sendKey(InputConnection ic, int keyCode, int metaState) {
        long now = SystemClock.uptimeMillis();
        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState));
        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, metaState));
    }

    private static void deleteWord(InputConnection ic, boolean backwards) {
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            ic.commitText("", 1);
            return;
        }
        if (backwards) {
            CharSequence t = ic.getTextBeforeCursor(64, 0);
            if (t == null || t.length() == 0) {
                return;
            }
            int i = t.length();
            while (i > 0 && Character.isWhitespace(t.charAt(i - 1))) {
                i--;
            }
            while (i > 0 && !Character.isWhitespace(t.charAt(i - 1))) {
                i--;
            }
            ic.deleteSurroundingText(t.length() - i, 0);
        } else {
            CharSequence t = ic.getTextAfterCursor(64, 0);
            if (t == null || t.length() == 0) {
                return;
            }
            int i = 0;
            while (i < t.length() && Character.isWhitespace(t.charAt(i))) {
                i++;
            }
            while (i < t.length() && !Character.isWhitespace(t.charAt(i))) {
                i++;
            }
            ic.deleteSurroundingText(0, i);
        }
    }
}
