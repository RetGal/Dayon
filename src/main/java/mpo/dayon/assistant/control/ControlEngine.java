package mpo.dayon.assistant.control;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;

import mpo.dayon.assistant.gui.AssistantFrameListener;
import mpo.dayon.assistant.network.NetworkAssistantEngine;
import mpo.dayon.common.concurrent.DefaultThreadFactoryEx;
import mpo.dayon.common.concurrent.Executable;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.message.NetworkKeyControlMessage;
import mpo.dayon.common.network.message.NetworkMouseControlMessage;
import mpo.dayon.common.utils.CapsLock;

import static java.lang.String.format;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static mpo.dayon.common.network.message.NetworkKeyControlMessage.KeyState.PRESSED;
import static mpo.dayon.common.network.message.NetworkKeyControlMessage.KeyState.RELEASED;

public class ControlEngine implements AssistantFrameListener {
	// mouse button values as defined by java.awt.event.MouseEvent
	public static final int BUTTON1 = 1;

	public static final int BUTTON2 = 2;

	public static final int BUTTON3 = 3;

	// java.awt.event.KeyEvent.VK_CAPS_LOCK
	static final int VK_CAPS_LOCK = 0x14;

	private final NetworkAssistantEngine network;

	private final ThreadPoolExecutor executor;

	public ControlEngine(NetworkAssistantEngine network) {
		this.network = network;
		executor = new ThreadPoolExecutor(1, 1, 0L, MILLISECONDS, new LinkedBlockingQueue<>());
		executor.setThreadFactory(new DefaultThreadFactoryEx("ControlEngine"));
	}

	@Override
	public void onMouseMove(final int xs, final int ys) {
		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				network.sendMouseControl(new NetworkMouseControlMessage(xs, ys));
			}
		});
	}

	@Override
	public void onMousePressed(final int xs, final int ys, final int button) {
		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				int xbutton = getActingMouseButton(button);
				if (xbutton != NetworkMouseControlMessage.UNDEFINED) {
					network.sendMouseControl(new NetworkMouseControlMessage(xs, ys, NetworkMouseControlMessage.ButtonState.PRESSED, xbutton));
				}
			}
		});
	}

	@Override
	public void onMouseReleased(final int x, final int y, final int button) {
		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				int xbutton = getActingMouseButton(button);
				if (xbutton != NetworkMouseControlMessage.UNDEFINED) {
					network.sendMouseControl(new NetworkMouseControlMessage(x, y, NetworkMouseControlMessage.ButtonState.RELEASED, xbutton));
				}
			}
		});
	}

	private static int getActingMouseButton(final int button) {
		if (BUTTON1 == button) {
			return NetworkMouseControlMessage.BUTTON1;
		}
		if (BUTTON2 == button) {
			return NetworkMouseControlMessage.BUTTON2;
		}
		if (BUTTON3 == button) {
			return NetworkMouseControlMessage.BUTTON3;
		}
		return NetworkMouseControlMessage.UNDEFINED;
	}

	@Override
	public void onMouseWheeled(final int x, final int y, final int rotations) {
		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				network.sendMouseControl(new NetworkMouseControlMessage(x, y, rotations));
			}
		});
	}

	/**
	 * Key code used to request the release of all keys still pressed
	 */
	private static final int RELEASE_ALL = -1;

	/**
	 * Remembers the keys which have been pressed so that only matching RELEASED events are sent
	 * Only accessed from the executor thread - do not read or write it from the AWT
	 * thread (a release event might be checked before its press event got executed).
	 */
	private final HashMap<Integer, Character> pressedKeys = new HashMap<>(4);

	/**
	 * From AWT thread (!)
	 */
	@Override
	public void onKeyPressed(final int keyCode, final char keyChar) {
		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				pressedKeys.put(keyCode, keyChar);
				network.sendKeyControl(new NetworkKeyControlMessage(PRESSED, keyCode, keyChar).withCapsLock(capsLockState(keyCode, keyChar)));
			}
		});
	}

	@SuppressWarnings("squid:S2447") // this is exacly why Boolean and not boolean is returned here..
	private static Boolean capsLockState(final int keyCode, final char keyChar) {
		if (keyCode == VK_CAPS_LOCK || !Character.isLetter(keyChar)) {
			return null;
		}
		return CapsLock.state();
	}

	/**
	 * From AWT thread (!)
	 */
	@Override
	public void onKeyReleased(final int keyCode, final char keyChar) {
		// -------------------------------------------------------------------------------------------------------------
		// E.g., Windows + R : [Windows.PRESSED] and then the focus is LOST =>
		// missing RELEASED events
		//
		// Currently trying to lease the 'assisted' in a consistent state - not
		// sure I should send the
		// [Windows] key and the like (e.g.,CTRL-ALT-DEL, etc...) at all ...
		// -------------------------------------------------------------------------------------------------------------
		if (keyCode == RELEASE_ALL) {
			Log.debug(format("Got keyCode %s keyChar '%s' - releasing all keys", keyCode, keyChar));
			executor.execute(new Executable(executor) {
				@Override
				protected void execute() {
					releaseAllKeys();
				}
			});
			return;
		}

		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				if (pressedKeys.containsKey(keyCode)) {
					// press char: the release char may differ, e.g. shift released first
					network.sendKeyControl(new NetworkKeyControlMessage(RELEASED, keyCode, pressedKeys.remove(keyCode)));
					return;
				}
				Log.warn(format("Not releasing unpressed keyCode %s keyChar '%s'", keyCode, keyChar));
			}
		});
	}

	private void releaseAllKeys() {
		try {
			for (Map.Entry<Integer, Character> entry : new ArrayList<>(pressedKeys.entrySet())) {
				network.sendKeyControl(new NetworkKeyControlMessage(RELEASED, entry.getKey(), entry.getValue()));
			}
		} finally {
			pressedKeys.clear();
		}
	}

	/**
	 * Called when the session ends - not from the executor thread. Nothing is sent
	 * as the connection is already gone: the assisted releases its keys on its own
	 * when the session is torn down
	 */
	public void reset() {
		executor.execute(new Executable(executor) {
			@Override
			protected void execute() {
				pressedKeys.clear();
			}
		});
	}

	/**
	 * Ends the thread, the engine must not be used anymore
	 */
	public void stop() {
		executor.shutdown();
	}

}