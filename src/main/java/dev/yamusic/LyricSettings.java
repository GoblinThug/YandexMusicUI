package dev.yamusic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** Persistent lyrics / display settings for the player settings screen. */
final class LyricSettings {
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-settings.txt");
	private static final Path LEGACY = FabricLoader.getInstance().getConfigDir().resolve("yamusic-lyrics.txt");

	enum ColorMode {
		COVER("Из обложки", -1),
		YANDEX("Яндекс", 0xFC3F1D),
		WHITE("Белый", 0xF2F2F4),
		PINK("Розовый", 0xFF7AB8),
		CYAN("Голубой", 0x5EC8FF),
		LIME("Лайм", 0x8DFF6A),
		GOLD("Золото", 0xFFC14A);

		final String label;
		final int rgb;

		ColorMode(String label, int rgb) {
			this.label = label;
			this.rgb = rgb;
		}

		ColorMode next() {
			ColorMode[] all = values();
			return all[(ordinal() + 1) % all.length];
		}
	}

	static boolean hudEnabled = true;
	static boolean worldEnabled = true;
	static boolean karaokeNeighbors = true;
	static boolean textOutline = false;
	static boolean textShadow = false;
	/** Outline radius in pixels (1–3). */
	static int outlineThickness = 1;
	/** Outline opacity 0.15–1.0. */
	static float outlineOpacity = 0.85f;
	/** Drop-shadow offset in pixels (1–4). */
	static int shadowOffset = 1;
	/** Shadow opacity 0.15–1.0. */
	static float shadowOpacity = 0.55f;
	static ColorMode colorMode = ColorMode.COVER;
	static double worldDistance = 18.0;
	static float worldScale = 1.0f;
	static UiTheme.Mode uiMode = UiTheme.Mode.DARK;
	static UiTheme.Accent uiAccent = UiTheme.Accent.RED;
	/** Widget idle transparency 0–100 in steps of 10 (100 = fully invisible). */
	static int idleTransparency = 80;
	static MusicService musicService = MusicService.YANDEX;

	private LyricSettings() {
	}

	static void load() {
		try {
			if (Files.isRegularFile(FILE)) {
				parse(Files.readString(FILE));
				return;
			}
			if (Files.isRegularFile(LEGACY)) {
				String raw = Files.readString(LEGACY).strip();
				if (raw.equals("off")) {
					hudEnabled = false;
					worldEnabled = false;
				} else if (raw.equals("on")) {
					hudEnabled = true;
					worldEnabled = true;
				} else {
					hudEnabled = !raw.contains("hud=off");
					worldEnabled = !raw.contains("world=off");
				}
				save();
			}
		} catch (IOException ignored) {
		}
		sync();
	}

	private static void parse(String raw) {
		for (String line : raw.split("\\R")) {
			String row = line.strip();
			if (row.isEmpty() || row.startsWith("#")) {
				continue;
			}
			int eq = row.indexOf('=');
			if (eq <= 0) {
				continue;
			}
			String key = row.substring(0, eq).strip();
			String val = row.substring(eq + 1).strip();
			switch (key) {
				case "hud" -> hudEnabled = !val.equals("off");
				case "world" -> worldEnabled = !val.equals("off");
				case "neighbors" -> karaokeNeighbors = !val.equals("off");
				case "outline" -> textOutline = !val.equals("off");
				case "shadow" -> textShadow = !val.equals("off");
				case "outlineThickness" -> outlineThickness = clampInt(val, 1, 3, outlineThickness);
				case "outlineOpacity" -> outlineOpacity = clampFloat(val, 0.15f, 1.0f, outlineOpacity);
				case "shadowOffset" -> shadowOffset = clampInt(val, 1, 4, shadowOffset);
				case "shadowOpacity" -> shadowOpacity = clampFloat(val, 0.15f, 1.0f, shadowOpacity);
				case "color" -> {
					try {
						colorMode = ColorMode.valueOf(val);
					} catch (IllegalArgumentException ignored) {
					}
				}
				case "distance" -> {
					try {
						worldDistance = Math.clamp(Double.parseDouble(val), 6.0, 40.0);
					} catch (NumberFormatException ignored) {
					}
				}
				case "scale" -> {
					try {
						worldScale = Math.clamp(Float.parseFloat(val), 0.55f, 2.2f);
					} catch (NumberFormatException ignored) {
					}
				}
				case "theme" -> {
					try {
						uiMode = UiTheme.Mode.valueOf(val);
					} catch (IllegalArgumentException ignored) {
					}
				}
				case "accent" -> {
					try {
						uiAccent = UiTheme.Accent.valueOf(val);
					} catch (IllegalArgumentException ignored) {
					}
				}
				case "idleTransparency" -> {
					int pct = clampInt(val, 0, 100, idleTransparency);
					idleTransparency = Math.round(pct / 10f) * 10;
				}
				case "service" -> {
					try {
						musicService = MusicService.valueOf(val);
					} catch (IllegalArgumentException ignored) {
					}
				}
				default -> {
				}
			}
		}
		sync();
	}

	private static int clampInt(String val, int min, int max, int fallback) {
		try {
			return Math.clamp(Integer.parseInt(val), min, max);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static float clampFloat(String val, float min, float max, float fallback) {
		try {
			return Math.clamp(Float.parseFloat(val), min, max);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	static void save() {
		sync();
		try {
			Files.writeString(FILE, """
				hud=%s
				world=%s
				neighbors=%s
				outline=%s
				shadow=%s
				outlineThickness=%d
				outlineOpacity=%.2f
				shadowOffset=%d
				shadowOpacity=%.2f
				color=%s
				distance=%.1f
				scale=%.2f
				theme=%s
				accent=%s
				idleTransparency=%d
				service=%s
				""".formatted(
				hudEnabled ? "on" : "off",
				worldEnabled ? "on" : "off",
				karaokeNeighbors ? "on" : "off",
				textOutline ? "on" : "off",
				textShadow ? "on" : "off",
				outlineThickness,
				outlineOpacity,
				shadowOffset,
				shadowOpacity,
				colorMode.name(),
				worldDistance,
				worldScale,
				uiMode.name(),
				uiAccent.name(),
				idleTransparency,
				musicService.name()
			).replace("\n", System.lineSeparator()));
		} catch (IOException ignored) {
		}
	}

	static void sync() {
		UiTheme.mode = uiMode;
		UiTheme.accent = uiAccent;
		UiTheme.apply();
		LyricOverlay.enabled = hudEnabled || worldEnabled;
		if (!worldEnabled) {
			LyricWorld.clear();
		}
	}

	static void cycleUiMode() {
		uiMode = uiMode.next();
		save();
	}

	static void cycleUiAccent() {
		uiAccent = uiAccent.next();
		save();
	}

	static void cycleMusicService() {
		musicService = musicService.next();
		save();
	}

	static void nudgeIdleTransparency(int deltaSteps) {
		idleTransparency = Math.clamp(idleTransparency + deltaSteps * 10, 0, 100);
		save();
	}

	/** Opacity left after fade: 0 = gone, 1 = fully opaque. */
	static float idleOpacity() {
		return 1f - idleTransparency / 100f;
	}

	static void setHudEnabled(boolean value) {
		hudEnabled = value;
		save();
	}

	static void setWorldEnabled(boolean value) {
		worldEnabled = value;
		save();
	}

	static void setNeighbors(boolean value) {
		karaokeNeighbors = value;
		save();
	}

	static void setTextOutline(boolean value) {
		textOutline = value;
		save();
	}

	static void setTextShadow(boolean value) {
		textShadow = value;
		save();
	}

	static void nudgeOutlineThickness(int delta) {
		outlineThickness = Math.clamp(outlineThickness + delta, 1, 3);
		save();
	}

	static void nudgeOutlineOpacity(float delta) {
		outlineOpacity = Math.clamp(outlineOpacity + delta, 0.15f, 1.0f);
		save();
	}

	static void nudgeShadowOffset(int delta) {
		shadowOffset = Math.clamp(shadowOffset + delta, 1, 4);
		save();
	}

	static void nudgeShadowOpacity(float delta) {
		shadowOpacity = Math.clamp(shadowOpacity + delta, 0.15f, 1.0f);
		save();
	}

	static void setColorMode(ColorMode mode) {
		colorMode = mode;
		save();
	}

	static void cycleColor() {
		setColorMode(colorMode.next());
	}

	static void nudgeDistance(double delta) {
		worldDistance = Math.clamp(worldDistance + delta, 6.0, 40.0);
		save();
	}

	static void nudgeScale(float delta) {
		worldScale = Math.clamp(worldScale + delta, 0.55f, 2.2f);
		save();
	}

	static int outlineArgb() {
		int a = Math.clamp(Math.round(outlineOpacity * 255f), 0, 255);
		return (a << 24);
	}

	static int shadowArgb() {
		int a = Math.clamp(Math.round(shadowOpacity * 255f), 0, 255);
		return (a << 24);
	}

	static String opacityLabel(float value) {
		return Math.round(value * 100f) + "%";
	}

	/** RGB 0xRRGGBB for 3D / karaoke accent. */
	static int colorRgb(Player.State state) {
		if (colorMode == ColorMode.COVER) {
			if (state != null && state.art() != null) {
				return state.art().palette.highlight() & 0xFFFFFF;
			}
			return McUi.YANDEX & 0xFFFFFF;
		}
		return colorMode.rgb & 0xFFFFFF;
	}

	static int colorArgb(Player.State state) {
		return 0xFF000000 | colorRgb(state);
	}

	static String distanceLabel() {
		if (worldDistance <= 10.0) {
			return "Близко";
		}
		if (worldDistance >= 28.0) {
			return "Далеко";
		}
		return "Обычная";
	}

	static String scaleLabel() {
		if (worldScale < 0.85f) {
			return "Мелкий";
		}
		if (worldScale > 1.25f) {
			return "Крупный";
		}
		return "Обычный";
	}
}
