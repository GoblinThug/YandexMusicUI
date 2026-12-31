package dev.yamusic;

/** Widget opacity: full on track change / Alt, then gently fades down. */
final class WidgetFade {
	private static final long HOLD_MS = 2800L;
	private static final long FADE_MS = 1400L;

	private static String lastTrackKey = "";
	private static long holdUntilMs;

	private WidgetFade() {
	}

	static float opacity(Player.State state, boolean forceFull) {
		if (forceFull) {
			return 1f;
		}
		float dim = LyricSettings.idleOpacity();
		if (dim >= 0.999f) {
			return 1f;
		}
		String key = state.title() + '\0' + state.artist() + '\0' + state.duration();
		long now = System.currentTimeMillis();
		if (!key.equals(lastTrackKey)) {
			lastTrackKey = key;
			holdUntilMs = now + HOLD_MS;
		}
		if (now <= holdUntilMs) {
			return 1f;
		}
		float t = (now - holdUntilMs) / (float) FADE_MS;
		if (t >= 1f) {
			return dim;
		}
		t = t * t * (3f - 2f * t);
		return 1f + (dim - 1f) * t;
	}

	/** Call when the user starts editing the widget so it pops back to full. */
	static void punch() {
		holdUntilMs = System.currentTimeMillis() + HOLD_MS;
	}
}
