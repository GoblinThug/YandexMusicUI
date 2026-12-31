package dev.yamusic;

/** UI look: base theme + accent color applied into {@link McUi} palette. */
final class UiTheme {
	enum Mode {
		DARK("Тёмная"),
		LIGHT("Светлая"),
		MINECRAFT("Minecraft");

		final String label;

		Mode(String label) {
			this.label = label;
		}

		Mode next() {
			Mode[] all = values();
			return all[(ordinal() + 1) % all.length];
		}
	}

	enum Accent {
		RED("Красный", 0xFC3F1D),
		ORANGE("Оранжевый", 0xFF8A1A),
		GOLD("Золотой", 0xE6A817),
		LIME("Лайм", 0x6BCB3C),
		CYAN("Голубой", 0x2EB7E6),
		BLUE("Синий", 0x3B7CFF),
		PURPLE("Фиолетовый", 0xA855F7),
		PINK("Розовый", 0xFF5FA8),
		WHITE("Белый", 0xE8E8EC);

		final String label;
		final int rgb;

		Accent(String label, int rgb) {
			this.label = label;
			this.rgb = rgb & 0xFFFFFF;
		}

		Accent next() {
			Accent[] all = values();
			return all[(ordinal() + 1) % all.length];
		}

		int argb() {
			return 0xFF000000 | rgb;
		}
	}

	static Mode mode = Mode.DARK;
	static Accent accent = Accent.RED;

	private UiTheme() {
	}

	static void apply() {
		switch (mode) {
			case LIGHT -> applyLight();
			case MINECRAFT -> applyMinecraft();
			default -> applyDark();
		}
		applyAccent();
	}

	/** Accent after base theme so contrast can follow the surface colors. */
	private static void applyAccent() {
		int accentArgb = accent.argb();
		// On light surfaces, deepen accents so they don't wash out.
		if (mode == Mode.LIGHT) {
			accentArgb = darken(accentArgb, accent == Accent.WHITE ? 0.08f : 0.12f);
			accentArgb = saturate(accentArgb, 1.18f);
		}
		boolean lightAccent = luminance(accentArgb) >= 0.62f;
		if (lightAccent) {
			// Keep a readable fill (not pure white) and dark label text.
			if (accent == Accent.WHITE) {
				accentArgb = mode == Mode.LIGHT ? 0xFFD0D0D8 : 0xFFE4E4E8;
			} else {
				accentArgb = darken(accentArgb, 0.08f);
			}
			McUi.ON_ACCENT = 0xFF14141C;
			McUi.YANDEX = accentArgb;
			McUi.YANDEX_SOFT = darken(accentArgb, 0.18f);
			McUi.ACCENT_HOVER = lighten(accentArgb, 18);
			McUi.ACCENT_DARK = 0xFF2A2A32;
			McUi.ACCENT_DISABLED = darken(accentArgb, 0.25f);
			McUi.ACCENT_EDGE = 0xFF4A4A55;
		} else {
			McUi.ON_ACCENT = 0xFFFFFFFF;
			McUi.YANDEX = accentArgb;
			McUi.YANDEX_SOFT = darken(accentArgb, 0.22f);
			McUi.ACCENT_HOVER = lighten(accentArgb, 28);
			McUi.ACCENT_DARK = darken(accentArgb, 0.45f);
			McUi.ACCENT_DISABLED = darken(accentArgb, 0.55f);
			McUi.ACCENT_EDGE = lighten(accentArgb, 70);
		}
	}

	private static void applyDark() {
		McUi.TEXT = 0xFFF2F2F4;
		McUi.TEXT_LIGHT = 0xFFFFFFFF;
		McUi.MUTED = 0xFF8E8E96;
		McUi.PANEL = 0xFF1E1E24;
		McUi.PANEL_INNER = 0xFF26262E;
		McUi.PANEL_TOP = 0xFF32323A;
		McUi.SLOT = 0xFF141418;
		McUi.SLOT_FILL = 0xFF1C1C22;
		McUi.BTN = 0xFF32323A;
		McUi.BTN_HOVER = 0xFF40404A;
		McUi.BTN_OFF = 0xFF222228;
		McUi.EDGE_LIGHT = 0xFF5A5A66;
		McUi.EDGE_DARK = 0xFF0A0A0E;
		McUi.SHADOW = 0x66000000;
		McUi.VOL = 0xFF3DDC84;
		McUi.VOL_DIM = 0xFF1F6B42;
		McUi.PROGRESS_TRACK = 0xFF2A2A32;
		McUi.DIVIDER = 0xFF33333C;
		McUi.SCRIM = 0xB806060A;
		McUi.ICON_PUPIL = 0xFF101014;
	}

	private static void applyLight() {
		McUi.TEXT = 0xFF1A1A22;
		McUi.TEXT_LIGHT = 0xFF101018;
		McUi.MUTED = 0xFF5A5A68;
		McUi.PANEL = 0xFFE4E4EC;
		McUi.PANEL_INNER = 0xFFF2F2F6;
		McUi.PANEL_TOP = 0xFFFAFAFC;
		McUi.SLOT = 0xFFCDCDD8;
		McUi.SLOT_FILL = 0xFFE6E6EE;
		McUi.BTN = 0xFFD2D2DC;
		McUi.BTN_HOVER = 0xFFC2C2CE;
		McUi.BTN_OFF = 0xFFBEBEC8;
		McUi.EDGE_LIGHT = 0xFFFFFFFF;
		McUi.EDGE_DARK = 0xFF90909E;
		McUi.SHADOW = 0x44000000;
		McUi.VOL = 0xFF1FA85A;
		McUi.VOL_DIM = 0xFF157A40;
		McUi.PROGRESS_TRACK = 0xFFC4C4D0;
		McUi.DIVIDER = 0xFFB0B0BC;
		McUi.SCRIM = 0x990E0E14;
		McUi.ICON_PUPIL = 0xFF202028;
	}

	private static void applyMinecraft() {
		McUi.TEXT = 0xFFFFFFFF;
		McUi.TEXT_LIGHT = 0xFFFFFFA0;
		McUi.MUTED = 0xFFA0A0A0;
		McUi.PANEL = 0xFFC6C6C6;
		McUi.PANEL_INNER = 0xFF8B8B8B;
		McUi.PANEL_TOP = 0xFFB0B0B0;
		McUi.SLOT = 0xFF373737;
		McUi.SLOT_FILL = 0xFF555555;
		McUi.BTN = 0xFF8B8B8B;
		McUi.BTN_HOVER = 0xFFA0A0A0;
		McUi.BTN_OFF = 0xFF6B6B6B;
		McUi.EDGE_LIGHT = 0xFFFFFFFF;
		McUi.EDGE_DARK = 0xFF373737;
		McUi.SHADOW = 0x88000000;
		McUi.VOL = 0xFF55FF55;
		McUi.VOL_DIM = 0xFF00AA00;
		McUi.PROGRESS_TRACK = 0xFF555555;
		McUi.DIVIDER = 0xFF555555;
		McUi.SCRIM = 0xC0101010;
		McUi.ICON_PUPIL = 0xFF202020;
	}

	private static float luminance(int argb) {
		float r = ((argb >>> 16) & 0xFF) / 255f;
		float g = ((argb >>> 8) & 0xFF) / 255f;
		float b = (argb & 0xFF) / 255f;
		return 0.2126f * r + 0.7152f * g + 0.0722f * b;
	}

	/** Mild saturation boost for washed-out light-theme accents. */
	private static int saturate(int argb, float factor) {
		int a = (argb >>> 24) & 0xFF;
		float r = ((argb >>> 16) & 0xFF) / 255f;
		float g = ((argb >>> 8) & 0xFF) / 255f;
		float b = (argb & 0xFF) / 255f;
		float avg = (r + g + b) / 3f;
		r = Math.clamp(avg + (r - avg) * factor, 0f, 1f);
		g = Math.clamp(avg + (g - avg) * factor, 0f, 1f);
		b = Math.clamp(avg + (b - avg) * factor, 0f, 1f);
		return (a << 24)
			| (Math.round(r * 255) << 16)
			| (Math.round(g * 255) << 8)
			| Math.round(b * 255);
	}

	static int darken(int argb, float amount) {
		amount = Math.clamp(amount, 0f, 1f);
		int a = (argb >>> 24) & 0xFF;
		int r = Math.round(((argb >>> 16) & 0xFF) * (1f - amount));
		int g = Math.round(((argb >>> 8) & 0xFF) * (1f - amount));
		int b = Math.round((argb & 0xFF) * (1f - amount));
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	static int lighten(int argb, int amount) {
		int a = (argb >>> 24) & 0xFF;
		int r = Math.min(255, ((argb >>> 16) & 0xFF) + amount);
		int g = Math.min(255, ((argb >>> 8) & 0xFF) + amount);
		int b = Math.min(255, (argb & 0xFF) + amount);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}
}
