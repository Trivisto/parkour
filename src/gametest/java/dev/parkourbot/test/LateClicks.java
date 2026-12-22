package dev.parkourbot.test;

import java.util.ArrayDeque;
import java.util.Queue;

/** Holds inventory clicks back before the server sees them, like a slow connection does. */
public final class LateClicks {
	public static volatile boolean hold;
	public static final Queue<Runnable> WAITING = new ArrayDeque<>();   // server thread only

	/** On the server thread. */
	public static int release() {
		hold = false;
		int n = WAITING.size();
		while (!WAITING.isEmpty()) WAITING.poll().run();
		return n;
	}
}
