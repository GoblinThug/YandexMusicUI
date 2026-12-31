package dev.yamusic;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Themed panels; colors come from {@link UiTheme#apply()}. */
final class McUi {
	static int YANDEX = 0xFFFC3F1D;
	static int YANDEX_SOFT = 0xFFC8361A;
	static int ACCENT_HOVER = 0xFFFF5530;
	static int ACCENT_DARK = 0xFF7A1C0C;
	static int ACCENT_DISABLED = 0xFF4A241C;
	static int ACCENT_EDGE = 0xFFFFC2B0;
	static int TEXT = 0xFFF2F2F4;
	static int TEXT_LIGHT = 0xFFFFFFFF;
	static int MUTED = 0xFF8E8E96;
	static int PANEL = 0xFF1E1E24;
	static int PANEL_INNER = 0xFF26262E;
	static int PANEL_TOP = 0xFF32323A;
	static int SLOT = 0xFF141418;
	static int SLOT_FILL = 0xFF1C1C22;
	static int BTN = 0xFF32323A;
	static int BTN_HOVER = 0xFF40404A;
	static int BTN_OFF = 0xFF222228;
	static int EDGE_LIGHT = 0xFF5A5A66;
	static int EDGE_DARK = 0xFF0A0A0E;
	static int SHADOW = 0x66000000;
	static int VOL = 0xFF3DDC84;
	static int VOL_DIM = 0xFF1F6B42;
	static int PROGRESS_TRACK = 0xFF2A2A32;
	static int DIVIDER = 0xFF33333C;
	static int SCRIM = 0xB806060A;
	static int ICON_PUPIL = 0xFF101014;
	/** Text on accent-colored buttons — stays light in every theme. */
	static int ON_ACCENT = 0xFFFFFFFF;

	private static float drawAlpha = 1f;

	static {
		UiTheme.apply();
	}

	private McUi() {
	}

	static void withAlpha(float alpha, Runnable draw) {
		float prev = drawAlpha;
		drawAlpha = Math.clamp(alpha, 0f, 1f);
		try {
			draw.run();
		} finally {
			drawAlpha = prev;
		}
	}

	/** Multiply the ARGB alpha channel by the current draw alpha. */
	static int c(int argb) {
		if (drawAlpha >= 0.999f) {
			return argb;
		}
		int a = Math.round(((argb >>> 24) & 0xFF) * drawAlpha);
		return (a << 24) | (argb & 0x00FFFFFF);
	}

	static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		g.fill(x + 3, y + 3, x + w + 3, y + h + 3, c(SHADOW));
		g.fill(x, y, x + w, y + h, c(PANEL));
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, c(PANEL_INNER));
		g.fill(x, y, x + w, y + 1, c(EDGE_LIGHT));
		g.fill(x, y, x + 1, y + h, c(EDGE_LIGHT));
		g.fill(x, y + h - 1, x + w, y + h, c(EDGE_DARK));
		g.fill(x + w - 1, y, x + w, y + h, c(EDGE_DARK));
		g.fill(x, y, x + w, y + 3, c(YANDEX));
		g.fill(x, y + 3, x + w, y + 4, c(YANDEX_SOFT));
		g.fill(x + 1, y + 4, x + w - 1, y + 5, c(PANEL_TOP));
	}

	static void softPanel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		g.fill(x + 2, y + 2, x + w + 2, y + h + 2, c(SHADOW));
		g.fill(x, y, x + w, y + h, c(PANEL));
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, c(PANEL_INNER));
		g.fill(x, y, x + w, y + 1, c(EDGE_LIGHT));
		g.fill(x, y, x + 1, y + h, c(EDGE_LIGHT));
		g.fill(x, y + h - 1, x + w, y + h, c(EDGE_DARK));
		g.fill(x + w - 1, y, x + w, y + h, c(EDGE_DARK));
		g.fill(x, y, x + 3, y + h, c(YANDEX));
	}

	static void inset(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		g.fill(x, y, x + w, y + h, c(SLOT));
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, c(SLOT_FILL));
		g.fill(x, y, x + w, y + 1, c(EDGE_DARK));
		g.fill(x, y, x + 1, y + h, c(EDGE_DARK));
		g.fill(x, y + h - 1, x + w, y + h, c(EDGE_LIGHT));
		g.fill(x + w - 1, y, x + w, y + h, c(EDGE_LIGHT));
	}

	static void divider(GuiGraphicsExtractor g, int x, int y, int w) {
		g.fill(x, y, x + w, y + 1, c(EDGE_DARK));
		g.fill(x, y + 1, x + w, y + 2, c(DIVIDER));
	}

	static void button(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hovered, boolean active) {
		int face = !active ? BTN_OFF : (hovered ? BTN_HOVER : BTN);
		g.fill(x, y, x + w, y + h, c(face));
		g.fill(x, y, x + w, y + 1, c(active ? EDGE_LIGHT : BTN_OFF));
		g.fill(x, y, x + 1, y + h, c(active ? EDGE_LIGHT : BTN_OFF));
		g.fill(x, y + h - 1, x + w, y + h, c(EDGE_DARK));
		g.fill(x + w - 1, y, x + w, y + h, c(EDGE_DARK));
		if (hovered && active) {
			g.fill(x + 1, y + 1, x + w - 1, y + 2, c(0x33FFFFFF));
		}
	}

	static void accentButton(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hovered, boolean active) {
		int face = !active ? ACCENT_DISABLED : (hovered ? ACCENT_HOVER : YANDEX);
		g.fill(x, y, x + w, y + h, c(face));
		g.fill(x, y, x + w, y + 1, c(ACCENT_EDGE));
		g.fill(x, y, x + 1, y + h, c(ACCENT_EDGE));
		g.fill(x, y + h - 1, x + w, y + h, c(ACCENT_DARK));
		g.fill(x + w - 1, y, x + w, y + h, c(ACCENT_DARK));
		if (hovered && active) {
			g.fill(x + 1, y + 1, x + w - 1, y + 2, c(0x44FFFFFF));
		}
	}

	static void roundButton(GuiGraphicsExtractor g, int x, int y, int size, boolean hovered, boolean active, boolean accent) {
		if (accent) {
			accentButton(g, x, y, size, size, hovered, active);
		} else {
			button(g, x, y, size, size, hovered, active);
		}
		int bg = PANEL_INNER;
		g.fill(x, y, x + 1, y + 1, c(bg));
		g.fill(x + size - 1, y, x + size, y + 1, c(bg));
		g.fill(x, y + size - 1, x + 1, y + size, c(bg));
		g.fill(x + size - 1, y + size - 1, x + size, y + size, c(bg));
	}

	static void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, float progress, int fill) {
		g.fill(x, y, x + w, y + h, c(SLOT));
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, c(PROGRESS_TRACK));
		int filled = Math.clamp(Math.round((w - 2) * Math.clamp(progress, 0f, 1f)), 0, w - 2);
		if (filled > 0) {
			g.fill(x + 1, y + 1, x + 1 + filled, y + h - 1, c(fill));
			g.fill(x + 1, y + 1, x + 1 + filled, y + 2, c(lighten(fill, 40)));
			if (filled >= 2) {
				g.fill(x + filled - 1, y + 1, x + 1 + filled, y + h - 1, c(lighten(fill, 55)));
			}
		}
	}

	static void volumeBar(GuiGraphicsExtractor g, int x, int y, int w, int h, float progress) {
		bar(g, x, y, w, h, progress, VOL);
		int filled = Math.clamp(Math.round((w - 2) * Math.clamp(progress, 0f, 1f)), 0, w - 2);
		if (filled > 0) {
			g.fill(x + 1, y + h / 2, x + 1 + filled, y + h - 1, c(VOL_DIM));
		}
	}

	/** Progress bar with a volume-style knob for seeking. */
	static void seekBar(GuiGraphicsExtractor g, int x, int y, int w, int h, float progress, boolean emphasize) {
		bar(g, x, y, w, h, progress, YANDEX);
		int knobW = 6;
		int travel = Math.max(0, w - knobW);
		int knobX = x + (int) Math.round(Math.clamp(progress, 0f, 1f) * travel);
		int knobY = y - 2;
		int knobH = h + 4;
		int face = emphasize ? TEXT_LIGHT : 0xFFE0E0E6;
		g.fill(knobX, knobY, knobX + knobW, knobY + knobH, c(face));
		g.fill(knobX + 1, knobY + 1, knobX + knobW - 1, knobY + 2, c(0x55FFFFFF));
		g.fill(knobX, knobY + knobH - 1, knobX + knobW, knobY + knobH, c(EDGE_DARK));
	}

	static void label(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color, boolean shadow) {
		g.text(font, text, x, y, c(color), shadow);
	}

	/** Karaoke / lyric line with optional outline + drop shadow from {@link LyricSettings}. */
	static void lyricText(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color) {
		if (text == null || text.isEmpty()) {
			return;
		}
		if (LyricSettings.textOutline) {
			int outline = c(LyricSettings.outlineArgb());
			int t = LyricSettings.outlineThickness;
			for (int ox = -t; ox <= t; ox++) {
				for (int oy = -t; oy <= t; oy++) {
					if (ox == 0 && oy == 0) {
						continue;
					}
					if (Math.max(Math.abs(ox), Math.abs(oy)) > t) {
						continue;
					}
					g.text(font, text, x + ox, y + oy, outline, false);
				}
			}
		}
		if (LyricSettings.textShadow) {
			int shadow = c(LyricSettings.shadowArgb());
			int o = LyricSettings.shadowOffset;
			g.text(font, text, x + o, y + o, shadow, false);
		}
		g.text(font, text, x, y, c(color), false);
	}

	static String clip(Font font, String text, int maxWidth) {
		if (font.width(text) <= maxWidth) {
			return text;
		}
		return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("…"))) + "…";
	}

	static void cover(GuiGraphicsExtractor g, int x, int y, int size, CoverArt art) {
		g.fill(x + 2, y + 2, x + size + 2, y + size + 2, c(SHADOW));
		inset(g, x, y, size, size);
		if (!CoverTexture.draw(g, x + 2, y + 2, size - 4, art, drawAlpha)) {
			g.fill(x + 2, y + 2, x + size - 2, y + size - 2, c(0xFF2A2A32));
			drawIcon(g, IconPack.Kind.SPEAKER, x + size / 2 - 7, y + size / 2 - 7, 14, MUTED);
		}
		g.fill(x + 1, y + 1, x + size - 1, y + 2, c(0x33FFFFFF));
	}

	static void drawIcon(GuiGraphicsExtractor g, IconPack.Kind kind, int x, int y, int size, int color) {
		if (IconPack.draw(g, kind, x, y, size, c(color))) {
			return;
		}
		color = c(color);
		int cx = x + size / 2;
		int cy = y + size / 2;
		switch (kind) {
			case PREV -> iconPrev(g, cx, cy, color);
			case PLAY -> iconPlay(g, cx, cy, color);
			case PAUSE -> iconPause(g, cx, cy, color);
			case NEXT -> iconNext(g, cx, cy, color);
			case HEART -> iconHeart(g, cx, cy, color, false);
			case HEART_ON -> iconHeart(g, cx, cy, color, true);
			case CROSS -> iconX(g, cx, cy, color);
			case EYE -> iconEye(g, cx, cy, color, true);
			case EYE_OFF -> iconEye(g, cx, cy, color, false);
			case SPEAKER -> iconSpeaker(g, cx, cy, color);
			case LOGOUT -> iconLogout(g, cx, cy, color);
			case SHUFFLE -> iconShuffle(g, cx, cy, color);
		}
	}

	private static int lighten(int argb, int amount) {
		int a = (argb >>> 24) & 0xFF;
		int r = Math.min(255, ((argb >>> 16) & 0xFF) + amount);
		int g = Math.min(255, ((argb >>> 8) & 0xFF) + amount);
		int b = Math.min(255, (argb & 0xFF) + amount);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	static void iconPlay(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 2, cy - 5, cx - 1, cy + 5, color);
		g.fill(cx - 1, cy - 4, cx + 1, cy + 4, color);
		g.fill(cx + 1, cy - 3, cx + 3, cy + 3, color);
		g.fill(cx + 3, cy - 1, cx + 5, cy + 1, color);
	}

	static void iconPause(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 4, cy - 5, cx - 1, cy + 5, color);
		g.fill(cx + 1, cy - 5, cx + 4, cy + 5, color);
	}

	static void iconPrev(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 5, cy - 4, cx - 3, cy + 4, color);
		g.fill(cx - 3, cy - 1, cx - 1, cy + 1, color);
		g.fill(cx - 1, cy - 3, cx + 1, cy + 3, color);
		g.fill(cx + 1, cy - 4, cx + 3, cy + 4, color);
		g.fill(cx + 3, cy - 5, cx + 5, cy + 5, color);
	}

	static void iconNext(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 5, cy - 5, cx - 3, cy + 5, color);
		g.fill(cx - 3, cy - 4, cx - 1, cy + 4, color);
		g.fill(cx - 1, cy - 3, cx + 1, cy + 3, color);
		g.fill(cx + 1, cy - 1, cx + 3, cy + 1, color);
		g.fill(cx + 3, cy - 4, cx + 5, cy + 4, color);
	}

	static void iconHeart(GuiGraphicsExtractor g, int cx, int cy, int color, boolean filled) {
		int paint = filled ? c(YANDEX) : color;
		g.fill(cx - 4, cy - 3, cx - 1, cy - 1, paint);
		g.fill(cx + 1, cy - 3, cx + 4, cy - 1, paint);
		g.fill(cx - 5, cy - 1, cx + 5, cy + 1, paint);
		g.fill(cx - 4, cy + 1, cx + 4, cy + 3, paint);
		g.fill(cx - 2, cy + 3, cx + 2, cy + 5, paint);
		g.fill(cx - 1, cy + 5, cx + 1, cy + 6, paint);
		if (!filled) {
			g.fill(cx - 2, cy - 1, cx + 2, cy + 2, c(PANEL_INNER));
		}
	}

	static void iconX(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 4, cy - 4, cx - 2, cy - 2, color);
		g.fill(cx + 2, cy - 4, cx + 4, cy - 2, color);
		g.fill(cx - 2, cy - 2, cx + 2, cy + 2, color);
		g.fill(cx - 4, cy + 2, cx - 2, cy + 4, color);
		g.fill(cx + 2, cy + 2, cx + 4, cy + 4, color);
		g.fill(cx - 1, cy - 3, cx + 1, cy - 1, color);
		g.fill(cx - 1, cy + 1, cx + 1, cy + 3, color);
	}

	static void iconEye(GuiGraphicsExtractor g, int cx, int cy, int color, boolean open) {
		g.fill(cx - 5, cy - 1, cx + 5, cy + 1, color);
		g.fill(cx - 3, cy - 3, cx + 3, cy - 1, color);
		g.fill(cx - 3, cy + 1, cx + 3, cy + 3, color);
		if (open) {
			g.fill(cx - 1, cy - 1, cx + 1, cy + 1, c(ICON_PUPIL));
		} else {
			g.fill(cx - 4, cy - 1, cx + 4, cy + 1, c(PANEL_INNER));
			g.fill(cx - 5, cy, cx + 5, cy + 1, color);
		}
	}

	static void iconSpeaker(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 4, cy - 2, cx - 1, cy + 2, color);
		g.fill(cx - 1, cy - 4, cx + 1, cy + 4, color);
		g.fill(cx + 2, cy - 2, cx + 3, cy - 1, color);
		g.fill(cx + 2, cy + 1, cx + 3, cy + 2, color);
		g.fill(cx + 4, cy - 3, cx + 5, cy - 2, color);
		g.fill(cx + 4, cy + 2, cx + 5, cy + 3, color);
	}

	/** Door + arrow — logout. */
	static void iconLogout(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 5, cy - 5, cx - 3, cy + 5, color);
		g.fill(cx - 5, cy - 5, cx + 1, cy - 3, color);
		g.fill(cx - 5, cy + 3, cx + 1, cy + 5, color);
		g.fill(cx - 1, cy - 1, cx + 3, cy + 1, color);
		g.fill(cx + 2, cy - 3, cx + 4, cy - 1, color);
		g.fill(cx + 2, cy + 1, cx + 4, cy + 3, color);
		g.fill(cx + 4, cy - 1, cx + 6, cy + 1, color);
	}

	/** Crossing arrows — shuffle / random order. */
	static void iconShuffle(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 5, cy - 3, cx - 2, cy - 2, color);
		g.fill(cx - 2, cy - 2, cx + 1, cy + 1, color);
		g.fill(cx + 1, cy + 1, cx + 3, cy + 3, color);
		g.fill(cx + 3, cy + 2, cx + 6, cy + 3, color);
		g.fill(cx + 4, cy + 1, cx + 5, cy + 4, color);

		g.fill(cx - 5, cy + 2, cx - 2, cy + 3, color);
		g.fill(cx - 2, cy + 1, cx + 1, cy - 1, color);
		g.fill(cx + 1, cy - 1, cx + 3, cy - 3, color);
		g.fill(cx + 3, cy - 3, cx + 6, cy - 2, color);
		g.fill(cx + 4, cy - 4, cx + 5, cy - 1, color);
	}
}
