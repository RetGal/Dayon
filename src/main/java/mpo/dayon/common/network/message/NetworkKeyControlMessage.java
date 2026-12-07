package mpo.dayon.common.network.message;

import java.io.*;

/**
 * From the assistant to the assisted.
 */
public class NetworkKeyControlMessage extends NetworkMessage {
	public enum KeyState {
		PRESSED, RELEASED,
	}

	private static final int PRESSED = 1;

	private static final int RELEASED = 1 << 1;

	private static final int CAPS_LOCK_STATE = 1 << 2;

	private static final int CAPS_LOCK_ON = 1 << 3;

	private final int info;

	private final int keyCode;
	
	private final char keyChar;

	public NetworkKeyControlMessage(KeyState buttonState, int keyCode, char keyChar) {
		this(buttonState == KeyState.PRESSED ? PRESSED : RELEASED, keyCode, keyChar);
	}

	private NetworkKeyControlMessage(int info, int keyCode, char keyChar) {
		this.info = info;
		this.keyCode = keyCode;
		this.keyChar = keyChar;
	}

	/**
	 * Caps Lock state to apply before the key event - ignored by legacy peers
	 *
	 * @param on the Caps Lock state or {@code null} when it is unknown
	 */
	public NetworkKeyControlMessage withCapsLock(Boolean on) {
		if (on == null) {
			return this;
		}
		return new NetworkKeyControlMessage(info | CAPS_LOCK_STATE | (on ? CAPS_LOCK_ON : 0), keyCode, keyChar);
	}

	@Override
    public NetworkMessageType getType() {
		return NetworkMessageType.KEY_CONTROL;
	}

	public int getKeyCode() {
		return keyCode;
	}
	
	public char getKeyChar() {
		return keyChar;
	}

	public boolean isPressed() {
		return (info & PRESSED) == PRESSED;
	}

	public boolean isReleased() {
		return (info & RELEASED) == RELEASED;
	}

	public boolean isCapsLockState() {
		return (info & CAPS_LOCK_STATE) == CAPS_LOCK_STATE;
	}

	public boolean isCapsLockOn() {
		return (info & CAPS_LOCK_ON) == CAPS_LOCK_ON;
	}

	@Override
    public int getWireSize() {
		return 11; // type (byte) + info (int) + keyCode (int) + keyChar (char)
	}

	@Override
    public void marshall(ObjectOutputStream out) throws IOException {
		marshallEnum(out, getType());
		out.writeInt(info);
		out.writeInt(keyCode);
		out.writeChar(keyChar);
	}

	public static NetworkKeyControlMessage unmarshall(ObjectInputStream in) throws IOException {
		final int info = in.readInt();
		final int keyCode = in.readInt();
		return new NetworkKeyControlMessage(info, keyCode, in.readChar());
	}

	public String toString() {
		return String.format("%s [%d] [%s]", toStringPressed(), keyCode, keyChar);
	}

	private String toStringPressed() {
		if (isPressed()) {
			if (!isCapsLockState()) {
				return "PRESSED";
			}
			return isCapsLockOn() ? "PRESSED CAPS_LOCK_ON" : "PRESSED CAPS_LOCK_OFF";
		}

		if (isReleased()) {
			return "RELEASED";
		}
		return "";
	}

}