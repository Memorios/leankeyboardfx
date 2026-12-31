package com.EdS.LeanKeyboardF.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class PhysicalLayoutsTest {
    private static Map<String, PhysicalLayouts.Layout> load(List<String> errors) throws IOException {
        // Unit tests run with the module directory as the working directory.
        InputStream in = new FileInputStream(new File("src/main/assets/physical_layouts.txt"));
        try {
            return PhysicalLayouts.parse(in, errors);
        } finally {
            in.close();
        }
    }

    @Test
    public void layoutFileHasNoErrors() throws IOException {
        List<String> errors = new ArrayList<>();
        Map<String, PhysicalLayouts.Layout> layouts = load(errors);
        assertTrue(errors.toString(), errors.isEmpty());
        assertTrue(layouts.size() > 0);
    }

    @Test
    public void everyLayoutDefinesAllNormalKeys() throws IOException {
        for (Map.Entry<String, PhysicalLayouts.Layout> entry : load(new ArrayList<String>()).entrySet()) {
            for (int slot = 0; slot < PhysicalLayouts.SLOTS; slot++) {
                assertNotNull(entry.getKey() + " slot " + slot, entry.getValue().normal[slot]);
            }
        }
    }

    @Test
    public void russianLayoutFollowsQwertyPositions() throws IOException {
        PhysicalLayouts.Layout ru = load(new ArrayList<String>()).get("ru");
        int q = PhysicalLayouts.slotOf(KeyEvent.KEYCODE_Q);
        int grave = PhysicalLayouts.slotOf(KeyEvent.KEYCODE_GRAVE);
        int two = PhysicalLayouts.slotOf(KeyEvent.KEYCODE_2);
        assertEquals("\u0439", ru.normal[q]);
        assertEquals("\u0419", ru.shifted[q]);
        assertEquals("\u0451", ru.normal[grave]);
        assertEquals("\"", ru.shifted[two]);
    }

    @Test
    public void everyCharacterKeyHasASlot() {
        assertEquals(47, PhysicalLayouts.SLOTS);
        for (int keyCode = KeyEvent.KEYCODE_A; keyCode <= KeyEvent.KEYCODE_Z; keyCode++) {
            assertTrue(PhysicalLayouts.slotOf(keyCode) >= 0);
        }
        assertEquals(-1, PhysicalLayouts.slotOf(KeyEvent.KEYCODE_SPACE));
    }

    @Test
    public void persianLayoutMatchesWindowsPersian() throws IOException {
        PhysicalLayouts.Layout fa = load(new ArrayList<String>()).get("fa");
        int q = PhysicalLayouts.slotOf(KeyEvent.KEYCODE_Q);
        int c = PhysicalLayouts.slotOf(KeyEvent.KEYCODE_C);
        assertEquals("\u0636", fa.normal[q]);
        assertEquals("\u064B", fa.shifted[q]);
        assertEquals("\u0632", fa.normal[c]);
        assertEquals("\u0698", fa.shifted[c]);
        assertEquals("\u200C", fa.spaceShifted);
    }
}
