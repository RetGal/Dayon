package mpo.dayon.common.gui.common;

import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;

public final class GuiUtilities {

    private GuiUtilities() {
    }

    public static String    getDefaultLookAndFeel() {
        for (UIManager.LookAndFeelInfo lookAndFeelInfo : UIManager.getInstalledLookAndFeels()) {
            if (lookAndFeelInfo.getName().equals("Nimbus")) {
                return lookAndFeelInfo.getClassName();
            }
        }
        return MetalLookAndFeel.class.getName();
    }
}
