package mpo.dayon.assisted.control;

import java.awt.AWTException;
import java.awt.Point;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import mpo.dayon.assisted.utils.ScreenUtilities;
import mpo.dayon.common.event.Subscriber;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.message.NetworkKeyControlMessage;
import mpo.dayon.common.network.message.NetworkMouseControlMessage;
import mpo.dayon.common.utils.CapsLock;
import mpo.dayon.common.utils.SystemUtilities;

import static java.awt.event.KeyEvent.*;

public class RobotNetworkControlMessageHandler implements NetworkControlMessageHandler {
	private static final int EXTENDED_KEY_CODE = 0x01000000;

	private static final long NOTIFICATION_INTERVAL_MS = 10_000L;

	private final Robot robot;

	private final List<Subscriber> subscribers = new ArrayList<>();

	private final Set<Integer> pressedKeys = new HashSet<>();

	// sent key code => pressed key code (VK_UNDEFINED if typed as unicode)
	private final Map<Integer, Integer> keyCodesOnPress = new HashMap<>();

	private final Object keyLock = new Object();

	private long lastNotificationTime;

	// Caps Lock state of the assisted before the first forced synchronisation (null until then)
	private Boolean capsLockStateBeforeSession;

	public RobotNetworkControlMessageHandler() {
		try {
			robot = new Robot();
			robot.setAutoDelay(1);
		} catch (AWTException ex) {
			throw new IllegalStateException(ex);
		}
	}

	RobotNetworkControlMessageHandler(Robot robot) {
		this.robot = robot;
	}

	@Override
	public void subscribe(Subscriber subscriber) {
		subscribers.add(subscriber);
	}

	private void shout(char bogusChar) {
		final long now = System.currentTimeMillis();
		if (now - lastNotificationTime < NOTIFICATION_INTERVAL_MS) {
			// do not flood the user with a modal dialog for every character
			Log.debug("Unable to type character '" + bogusChar + "'");
			return;
		}
		lastNotificationTime = now;
		subscribers.forEach(subscriber -> subscriber.digest(String.valueOf(bogusChar)));
	}

	/**
	 * Should not block as called from the network incoming message thread (!)
	 */
	@Override
	public void handleMessage(NetworkMouseControlMessage message) {
		final Point absoluteLocation = ScreenUtilities.toAbsoluteLocation(new Point(message.getX(), message.getY()));
		// Move first, otherwise a press/release/wheel would be applied at the previous
		// pointer location (press -> move -> release would even be a drag).
		robot.mouseMove(absoluteLocation.x, absoluteLocation.y);
		if (message.isPressed()) {
			if (message.isButton1()) {
				robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
			} else if (message.isButton2()) {
				robot.mousePress(InputEvent.BUTTON2_DOWN_MASK);
			} else if (message.isButton3()) {
				robot.mousePress(InputEvent.BUTTON3_DOWN_MASK);
			}
		} else if (message.isReleased()) {
			if (message.isButton1()) {
				robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
			} else if (message.isButton2()) {
				robot.mouseRelease(InputEvent.BUTTON2_DOWN_MASK);
			} else if (message.isButton3()) {
				robot.mouseRelease(InputEvent.BUTTON3_DOWN_MASK);
			}
		} else if (message.isWheel()) {
			robot.mouseWheel(message.getRotations());
		}
	}

	/**
	 * Should not block as called from the network incoming message thread (!)
	 */
	@Override
	public void handleMessage(NetworkKeyControlMessage message) {
		synchronized (keyLock) {
			if (message.isCapsLockState()) {
				setCapsLock(message.isCapsLockOn());
			}
			if (message.isPressed()) {
				try {
					pressKey(message);
				} catch (IllegalArgumentException ex) {
					Log.error("Error while handling " + message);
					shout(message.getKeyChar());
				}
			} else if (message.isReleased()) {
				try {
					releaseKey(message);
				} catch (IllegalArgumentException ex) {
					Log.error("Error while handling " + message);
				}
			}
		}
	}

	private void setCapsLock(boolean capsLockOn) {
		if (capsLockStateBeforeSession == null) {
			// remember the assisted's own state before forcing the assistant's one
			capsLockStateBeforeSession = CapsLock.state();
		}
		if (CapsLock.set(capsLockOn, robot)) {
			Log.debug("Setting Caps Lock to %s", () -> String.valueOf(capsLockOn));
		}
	}

	/**
	 * Releases all keys which are still pressed. Called from the GUI thread when the session ends
	 */
	@Override
	public void releaseAll() {
		synchronized (keyLock) {
			for (Integer keyCode : new ArrayList<>(pressedKeys)) {
				try {
					robot.keyRelease(keyCode);
				} catch (IllegalArgumentException ex) {
					Log.warn("Error releasing KeyCode " + keyCode);
				}
			}
			pressedKeys.clear();
			keyCodesOnPress.clear();
			restoreCapsLock();
		}
	}

	/**
	 * The Caps Lock state has been forced during the session - restore the assisted's own
	 * one so that its local keyboard behaves as before once the session is over.
	 */
	private void restoreCapsLock() {
		if (capsLockStateBeforeSession != null) {
			CapsLock.set(capsLockStateBeforeSession, robot);
			capsLockStateBeforeSession = null;
		}
	}

	private void pressKey(NetworkKeyControlMessage message) {
		int keyCode = getMappedKeyCode(message, isAltDown());
		if (keyCode != VK_UNDEFINED) {
			if (keyCode == VK_ALT_GRAPH && SystemUtilities.OS == SystemUtilities.Os.WINDOWS) {
				robot.keyPress(VK_CONTROL);
				pressedKeys.add(VK_CONTROL);
				robot.keyPress(VK_ALT);
				pressedKeys.add(VK_ALT);
				Log.debug("KeyCode ALT_GRAPH %s", () -> String.valueOf(message));
				return;
			}
			Log.debug("KeyCode %s", () -> String.valueOf(message));
			try {
				robot.keyPress(keyCode);
				pressedKeys.add(keyCode);
				keyCodesOnPress.put(message.getKeyCode(), keyCode);
				return;
			} catch (IllegalArgumentException ie) {
				Log.debug("Proceeding with plan B");
			}
		}
		Log.debug("Undefined KeyCode %s", () -> String.valueOf(message));
		if (message.getKeyChar() != CHAR_UNDEFINED) {
			int dec = message.getKeyChar();
			Log.debug("KeyChar as unicode " + dec + " %s", () -> String.valueOf(message));
			pressedKeys.forEach(robot::keyRelease);
			typeUnicode(dec);
			pressedKeys.forEach(robot::keyPress);
			keyCodesOnPress.put(message.getKeyCode(), VK_UNDEFINED);
			return;
		}
		Log.warn("Undefined KeyChar " + message);
	}

	/**
	 * The virtual key code sent by the assistant is layout dependent. Characters
	 * which have a dedicated (layout independent) key code are mapped by their
	 * character. Everything else is kept as is, except non latin characters which
	 * have no injectable virtual key code - those are typed as unicode by the caller.
	 * The same applies to Alt/AltGr characters (e.g. de_CH AltGr+2 => '@') and to punctuation
	 * keys whose character does not belong to their key code (e.g. de_CH Shift+¨ => '!' sent
	 * as VK_CLOSE_BRACKET): the robot may press another key for them.
	 */
	private static int getMappedKeyCode(NetworkKeyControlMessage message, boolean altDown) {
		int keyCode = message.getKeyCode();
		if (keyCode == VK_UNDEFINED || isModifier(keyCode) || isKeypad(keyCode)) {
			return keyCode;
		}
		char keyChar = message.getKeyChar();
		if (keyChar == CHAR_UNDEFINED || Character.isISOControl(keyChar)) {
			return keyCode;
		}
		int extendedKeyCode = KeyEvent.getExtendedKeyCodeForChar(keyChar);
		if (extendedKeyCode >= EXTENDED_KEY_CODE) {
			// e.g. cyrillic or greek - there is no virtual key code which could be
			// pressed reliably, so let the caller type the character as unicode.
			return VK_UNDEFINED;
		}
		if ((altDown || !isCharacterKey(keyCode)) && !isCharacterKey(extendedKeyCode) && keyCode != extendedKeyCode) {
			return VK_UNDEFINED;
		}
		if (isCharacterKey(extendedKeyCode) && keyCode != extendedKeyCode) {
			Log.debug("%s mapped to [" + extendedKeyCode + "]", () -> String.valueOf(message));
			return extendedKeyCode;
		}
		return keyCode;
	}

	// AltGr is emulated as Ctrl+Alt on Windows
	private boolean isAltDown() {
		return pressedKeys.contains(VK_ALT_GRAPH) || pressedKeys.contains(VK_ALT);
	}

	private static boolean isModifier(int keyCode) {
		return keyCode == VK_SHIFT || keyCode == VK_CONTROL || keyCode == VK_ALT || keyCode == VK_META || keyCode == VK_ALT_GRAPH
				|| keyCode == VK_WINDOWS || keyCode == VK_CONTEXT_MENU;
	}

	private static boolean isKeypad(int keyCode) {
		return keyCode >= VK_NUMPAD0 && keyCode <= VK_DIVIDE;
	}

	private static boolean isCharacterKey(int keyCode) {
		return (keyCode >= VK_A && keyCode <= VK_Z) || (keyCode >= VK_0 && keyCode <= VK_9) || keyCode == VK_SPACE;
	}

	private void typeUnicode(int keyCode) {
		switch (SystemUtilities.OS) {
			case WINDOWS:
				typeWindowsUnicode(keyCode);
				break;
			case MAC:
				typeMacUnicode(keyCode);
				break;
			default:
				typeLinuxUnicode(keyCode);
				break;
		}
	}

	private void releaseKey(NetworkKeyControlMessage message) {
		final Integer keyCodeOnPress = keyCodesOnPress.remove(message.getKeyCode());
		int keyCode = keyCodeOnPress != null ? keyCodeOnPress : getMappedKeyCode(message, isAltDown());
		if (keyCode != VK_UNDEFINED) {
			if (keyCode == VK_ALT_GRAPH && SystemUtilities.OS == SystemUtilities.Os.WINDOWS) {
				robot.keyRelease(VK_ALT);
				pressedKeys.remove(VK_ALT);
				robot.keyRelease(VK_CONTROL);
				pressedKeys.remove(VK_CONTROL);
				Log.debug("KeyCode ALT_GRAPH %s", () -> String.valueOf(message));
				return;
			}
			if (pressedKeys.contains(keyCode)) {
				Log.debug("KeyCode %s", () -> String.valueOf(message));
				try {
					robot.keyRelease(keyCode);
					pressedKeys.remove(keyCode);
				} catch (IllegalArgumentException ie) {
					Log.warn("Error releasing KeyCode " + message);
				}
			} else {
				Log.debug("KeyCode %s was typed as unicode", () -> String.valueOf(message));
			}
			return;
		}
		Log.debug("Undefined KeyCode %s", () -> String.valueOf(message));
	}

	/**
	 * Unicode characters are typed in decimal on Windows ä => 228
	 */
	private void typeWindowsUnicode(int keyCode) {
		robot.keyPress(VK_ALT);
		// simulate a numpad key press for each digit
		int len= keyCode > 9999 ? 4 : 3;
		for (int i = len; i >= 0; --i) {
			int code = keyCode / (int) (Math.pow(10, i)) % 10 + VK_NUMPAD0;
			robot.keyPress(code);
			robot.keyRelease(code);
		}
		robot.keyRelease(VK_ALT);
	}

	/**
	 * Unicode characters are typed in hex on macOS ä => 00e4
	 * Requires the "Unicode Hex Input" input source to be active.
	 */
	private void typeMacUnicode(int keyCode) {
		robot.keyPress(VK_ALT);
		for (char c : String.format("%04x", keyCode).toCharArray()) {
			int code = Character.toUpperCase(c);
			robot.keyPress(code);
			robot.keyRelease(code);
		}
		robot.keyRelease(VK_ALT);
	}

	/**
	 * Unicode characters are typed in hex on Linux ä => e4
	 */
	private void typeLinuxUnicode(int keyCode) {
		robot.keyPress(VK_CONTROL);
		robot.keyPress(VK_SHIFT);
		robot.keyPress(VK_U);
		robot.keyRelease(VK_U);
		robot.keyRelease(VK_SHIFT);
		robot.keyRelease(VK_CONTROL);
		char[] charArray = Integer.toHexString(keyCode).toCharArray();
		// simulate a key press/release for each char
		// char[] { 'e', '4' }  => keyPress(69), keyRelease(69), keyPress(52), keyRelease(52)
		for (char c : charArray) {
			int code = Character.toUpperCase(c);
			robot.keyPress(code);
			robot.keyRelease(code);
		}
		robot.keyPress(VK_ENTER);
		robot.keyRelease(VK_ENTER);
	}
}