package dev.yamusic;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lyrics fetch + HUD karaoke under the now-playing widget.
 * Display flags live in {@link LyricSettings}; 3D is {@link LyricWorld}.
 */
final class LyricOverlay {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");

	/** Combined flag mirrored from {@link LyricSettings}. */
	static boolean enabled = true;

	private static final AtomicInteger fetchGen = new AtomicInteger();
	private static volatile SyncedLyrics lyrics = new SyncedLyrics(List.of());
	private static volatile String trackKey = "";
	private static volatile boolean loading;
	private static volatile String status = "";

	private LyricOverlay() {
	}

	static void loadSetting() {
		LyricSettings.load();
	}

	static boolean hudEnabled() {
		return LyricSettings.hudEnabled;
	}

	static boolean worldEnabled() {
		return LyricSettings.worldEnabled;
	}

	/** Combined: either display mode is on. */
	static boolean anyEnabled() {
		return LyricSettings.hudEnabled || LyricSettings.worldEnabled;
	}

	static void setEnabled(boolean value) {
		LyricSettings.setHudEnabled(value);
		LyricSettings.setWorldEnabled(value);
	}

	static void toggle() {
		boolean on = !anyEnabled();
		LyricSettings.setHudEnabled(on);
		LyricSettings.setWorldEnabled(on);
	}

	static void clear() {
		fetchGen.incrementAndGet();
		lyrics = new SyncedLyrics(List.of());
		trackKey = "";
		loading = false;
		status = "";
		LyricWorld.clear();
	}

	static SyncedLyrics lyrics() {
		return lyrics;
	}

	static boolean loading() {
		return loading;
	}

	static String status() {
		return status;
	}

	static boolean hasLyrics() {
		return lyrics != null && !lyrics.empty();
	}

	static void request(YandexApi api, YandexApi.Track track) {
		if (track == null) {
			clear();
			return;
		}
		String key = LyricsClient.cacheKey(track.id(), track.title(), track.artist(), track.durationMs());
		if (key.equals(trackKey) && (hasLyrics() || loading)) {
			return;
		}
		trackKey = key;
		lyrics = new SyncedLyrics(List.of());
		loading = true;
		status = "Ищу текст…";
		LyricWorld.clear();
		int gen = fetchGen.incrementAndGet();
		String id = track.id();
		String title = track.title();
		String artist = track.artist();
		long duration = track.durationMs();
		Thread.ofVirtual().name("YaMusic lyrics").start(() -> {
			try {
				SyncedLyrics next = LyricsClient.fetch(api, id, title, artist, duration);
				if (fetchGen.get() != gen) {
					return;
				}
				if (next == null || next.empty()) {
					lyrics = new SyncedLyrics(List.of());
					status = "Нет синхронного текста";
					LOG.info("No lyrics for {} — {}", artist, title);
				} else {
					lyrics = next;
					status = "";
					LOG.info("Lyrics ready: {} lines for {} — {}", next.lines.size(), artist, title);
				}
			} catch (Exception e) {
				if (fetchGen.get() == gen) {
					lyrics = new SyncedLyrics(List.of());
					status = "Ошибка загрузки текста";
					LOG.warn("Lyrics fetch failed for {} — {}", artist, title, e);
				}
			} finally {
				if (fetchGen.get() == gen) {
					loading = false;
				}
			}
		});
	}

	static void tick(Player.State state) {
	}

	/** Under-widget karaoke: previous / current / next. */
	static void render(GuiGraphicsExtractor g, Font font, Player.State state, int sw, int sh, float alpha) {
		if (!LyricSettings.hudEnabled || !state.ready() || alpha <= 0.02f) {
			return;
		}
		SyncedLyrics ly = lyrics;
		if (loading) {
			drawUnderWidgetStatus(g, font, "Ищу текст…", sw, sh, alpha);
			return;
		}
		if (ly == null || ly.empty()) {
			if (status != null && !status.isBlank()) {
				drawUnderWidgetStatus(g, font, status, sw, sh, alpha);
			}
			return;
		}
		McUi.withAlpha(alpha, () -> drawKaraoke(g, font, state, ly, sw, sh));
	}

	private static void drawUnderWidgetStatus(GuiGraphicsExtractor g, Font font, String msg, int sw, int sh, float alpha) {
		McUi.withAlpha(alpha, () -> {
			int x = MusicScreen.widgetX + 8;
			int y = karaokeY(sh);
			McUi.label(g, font, McUi.clip(font, msg, Math.max(120, Math.min(sw - x - 12, 280))), x, y, McUi.MUTED, false);
		});
	}

	private static int karaokeY(int sh) {
		int y = MusicScreen.widgetY + MusicScreen.WIDGET_H + 8;
		if (y + 48 > sh - 24) {
			y = Math.max(8, MusicScreen.widgetY - 52);
		}
		return y;
	}

	private static void drawKaraoke(GuiGraphicsExtractor g, Font font, Player.State state, SyncedLyrics ly, int sw, int sh) {
		int li = ly.lineAt(state.elapsed());
		if (li < 0) {
			return;
		}
		int x = MusicScreen.widgetX;
		int y = karaokeY(sh);
		int maxW = Math.max(160, Math.min(sw - x - 12, 280));
		int accent = LyricSettings.colorArgb(state);
		int activeRgb = 0xFF000000 | LyricSettings.colorRgb(state);
		if (LyricSettings.karaokeNeighbors) {
			drawKaraokeRow(g, font, ly, li - 1, x, y, maxW, 0xFF6E6E76, false, accent);
			drawKaraokeRow(g, font, ly, li, x, y + 14, maxW, activeRgb, true, accent);
			drawKaraokeRow(g, font, ly, li + 1, x, y + 28, maxW, 0xFF8A8A94, false, accent);
		} else {
			drawKaraokeRow(g, font, ly, li, x, y + 14, maxW, activeRgb, true, accent);
		}
	}

	private static void drawKaraokeRow(
		GuiGraphicsExtractor g, Font font, SyncedLyrics ly, int index,
		int x, int y, int maxW, int color, boolean active, int accent
	) {
		if (index < 0 || index >= ly.lines.size()) {
			return;
		}
		String text = ly.lines.get(index).text();
		if (text.isBlank()) {
			return;
		}
		String clipped = McUi.clip(font, text, maxW - (active ? 10 : 0));
		if (active) {
			g.fill(x, y - 2, x + 3, y + font.lineHeight + 1, McUi.c(accent));
			g.fill(x + 3, y - 2, x + font.width(clipped) + 12, y + font.lineHeight + 1, McUi.c(0x66000000));
		}
		McUi.lyricText(g, font, clipped, x + 8, y, color);
	}
}
