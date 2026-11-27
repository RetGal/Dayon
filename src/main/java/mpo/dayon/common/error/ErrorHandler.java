package mpo.dayon.common.error;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;

import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import mpo.dayon.common.log.Log;

import static java.lang.String.format;
import static mpo.dayon.common.babylon.Babylon.translate;

public final class ErrorHandler {
    private static JFrame frame;

    private ErrorHandler() {
    }

    /**
     * Displays a self-closing translated warning message
     */
    public static void warn(final String message) {

        if (frame != null) {
            final String text = format("<html>%s<br/>%s<br/>%s</html>", translate("keyboard.error.msg1"),
                    translate("keyboard.error.msg2", message), translate("keyboard.error.msg3", message));
            showOnEdt(text, translate("keyboard.error"), JOptionPane.WARNING_MESSAGE);
        } else {
            Log.error("Unable to display error message " + message);
        }

    }

    /**
     * Displays a self-closing raw error message
     */
    public static void error(String message, Throwable error){

        if (frame != null) {
            final String errorMessage = error == null ? null : error.getMessage();
            showOnEdt(errorMessage, message, JOptionPane.ERROR_MESSAGE);
        } else {
            Log.error("Unable to display error message " + message);
        }

    }

    /**
     * Displays the dialog on the event dispatcher thread without blocking the caller (which may be a worker thread)
     */
    private static void showOnEdt(String text, String title, int messageType) {
        final JFrame owner = frame;
        SwingUtilities.invokeLater(() -> {
            final JLabel label = new JLabel(text);
            getTimer(label).start();
            JOptionPane.showMessageDialog(owner, label, title, messageType);
        });
    }

    private static Timer getTimer(JLabel label) {
        ActionListener ac = new ActionListener() {
            private int timeLeft = 4;

            @Override
            public void actionPerformed(ActionEvent e) {
                if (timeLeft > 0) {
                    --timeLeft;
                } else {
                    ((Timer) e.getSource()).stop();
                    if (SwingUtilities.getWindowAncestor(label) != null) {
                        SwingUtilities.getWindowAncestor(label).setVisible(false);
                    }
                }
            }
        };

        Timer timer = new Timer(1000, ac);
        timer.setInitialDelay(0);
        return timer;
    }

    public static void attachFrame(JFrame frame) {
        ErrorHandler.frame = frame;
    }
}
