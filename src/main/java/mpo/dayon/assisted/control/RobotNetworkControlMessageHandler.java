package mpo.dayon.assisted.control;

import java.awt.AWTException;
import java.awt.Point;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import mpo.dayon.assisted.utils.ScreenUtilities;
import mpo.dayon.common.event.Subscriber;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.message.NetworkKeyControlMessage;
import mpo.dayon.common.network.message.NetworkMouseControlMessage;

import static java.awt.event.KeyEvent.*;

public class RobotNetworkControlMessageHandler implements NetworkControlMessageHandler {
	private final Robot robot;

	private final List<Subscriber> subscribers = new ArrayList<>();

	private static final char UNIX_SEPARATOR_CHAR = '/';

	private final Set<Integer> pressedKeys = new HashSet<>();

	private final Object keyLock = new Object();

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
		subscribers.forEach(subscriber -> subscriber.digest(String.valueOf(bogusChar)));
	}

	/**
	 * Should not block as called from the network incoming message thread (!)
	 */
	@Override
	public void handleMessage(NetworkMouseControlMessage message) {
		final Point absoluteLocation = ScreenUtilities.toAbsoluteLocation(new Point(message.getX(), message.getY()));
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
		robot.mouseMove(absoluteLocation.x, absoluteLocation.y);
	}

	/**
	 * Should not block as called from the network incoming message thread (!)
	 */
	@Override
	public void handleMessage(NetworkKeyControlMessage message) {
		synchronized (keyLock) {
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
		}
	}

	private void pressKey(NetworkKeyControlMessage message) {
		int keyCode = getMappedKeyCode(message);
		if (keyCode != VK_UNDEFINED) {
			if (keyCode == VK_ALT_GRAPH && File.separatorChar != UNIX_SEPARATOR_CHAR) {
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
			return;
		}
		Log.warn("Undefined KeyChar " + message);
	}

	private static int getMappedKeyCode(NetworkKeyControlMessage message) {
		int keyCode = message.getKeyCode();
		if (keyCode == VK_UNDEFINED || keyCode == VK_SHIFT || keyCode == VK_CONTROL || keyCode == VK_ALT || keyCode == VK_META || keyCode == VK_ALT_GRAPH) {
			return keyCode;
		}
		int extendedKeyCode = KeyEvent.getExtendedKeyCodeForChar(message.getKeyChar());
		if (extendedKeyCode != 0 && keyCode != extendedKeyCode) {
			Log.debug("%s mapped to [" + extendedKeyCode + "]", () -> String.valueOf(message));
			return extendedKeyCode;
		}
		return keyCode;
	}

	private void typeUnicode(int keyCode) {
		if (File.separatorChar == UNIX_SEPARATOR_CHAR) {
			typeLinuxUnicode(keyCode);
			return;
		}
		typeWindowsUnicode(keyCode);
	}

	private void releaseKey(NetworkKeyControlMessage message) {
		int keyCode = getMappedKeyCode(message);
		if (keyCode != VK_UNDEFINED) {
			if (keyCode == VK_ALT_GRAPH && File.separatorChar != UNIX_SEPARATOR_CHAR) {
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
		Log.warn("Undefined KeyCode " + message);
	}

	/**
	 * Unicode characters are typed in decimal on Windows ä => 228
	 */
	private void typeWindowsUnicode(int keyCode) {
		robot.keyPress(VK_ALT);
		// simulate a numpad key press for each digit
		for (int i = 3; i >= 0; --i) {
			int code = keyCode / (int) (Math.pow(10, i)) % 10 + VK_NUMPAD0;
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