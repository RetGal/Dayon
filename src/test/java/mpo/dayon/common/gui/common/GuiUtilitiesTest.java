package mpo.dayon.common.gui.common;

import org.junit.jupiter.api.Test;

import static mpo.dayon.common.gui.common.GuiUtilities.getDefaultLookAndFeel;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GuiUtilitiesTest {

    @Test
    void shouldObtainTheDefaultLookAndFeel() {
        // when, then
        assertNotNull(getDefaultLookAndFeel());
    }
}
