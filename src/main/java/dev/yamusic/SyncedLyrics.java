package dev.yamusic;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Timed lyric lines with per-word windows (enhanced LRC or estimated from the line). */
final class SyncedLyrics {
	private static final Pattern LINE = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]\\s*(.*)");
	private static final Pattern WORD = Pattern.compile("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>([^<]*)");
	private static final Pattern STRIP_WORD = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");

	record Word(String text, long startMs, long endMs) {}

	record Line(long startMs, long endMs, String text, List<Word> words) {}

	final List<Line> lines;

	SyncedLyrics(List<Line> lines) {
		this.lines = List.copyOf(lines);
	}

	boolean empty() {
		return lines.isEmpty();
	}

	int lineAt(long posMs) {
		int lo = 0;
		int hi = lines.size() - 1;
		int ans = -1;
		while (lo <= hi) {
			int mid = (lo + hi) >>> 1;
			if (lines.get(mid).startMs() <= posMs) {
				ans = mid;
				lo = mid + 1;
			} else {
				hi = mid - 1;
			}
		}
		return ans;
	}

	static SyncedLyrics parse(String lrc, long durationMs) {
		if (lrc == null || lrc.isBlank()) {
			return new SyncedLyrics(List.of());
		}
		List<long[]> starts = new ArrayList<>();
		List<String> texts = new ArrayList<>();
		for (String raw : lrc.split("\\R")) {
			String row = raw.strip();
			if (row.isEmpty() || row.regionMatches(true, 0, "[offset:", 0, 8)) {
				continue;
			}
			Matcher m = LINE.matcher(row);
			if (!m.matches()) {
				continue;
			}
			starts.add(new long[]{stamp(m.group(1), m.group(2), m.group(3))});
			texts.add(m.group(4) == null ? "" : m.group(4).strip());
		}
		List<Line> out = new ArrayList<>(texts.size());
		for (int i = 0; i < texts.size(); i++) {
			long start = starts.get(i)[0];
			long end = i + 1 < texts.size()
				? starts.get(i + 1)[0]
				: (durationMs > start ? durationMs : start + 4000L);
			String raw = texts.get(i);
			List<Word> words = parseWords(raw, start, end);
			String plain = STRIP_WORD.matcher(raw).replaceAll("").replaceAll("\\s+", " ").strip();
			out.add(new Line(start, end, plain, words));
		}
		return new SyncedLyrics(out);
	}

	private static List<Word> parseWords(String raw, long start, long end) {
		Matcher m = WORD.matcher(raw);
		List<long[]> stamps = new ArrayList<>();
		List<String> parts = new ArrayList<>();
		while (m.find()) {
			String piece = m.group(4) == null ? "" : m.group(4).strip();
			if (piece.isEmpty()) {
				continue;
			}
			stamps.add(new long[]{stamp(m.group(1), m.group(2), m.group(3))});
			parts.add(piece);
		}
		if (!parts.isEmpty()) {
			List<Word> words = new ArrayList<>(parts.size());
			for (int i = 0; i < parts.size(); i++) {
				long wStart = stamps.get(i)[0];
				long wEnd = i + 1 < parts.size() ? stamps.get(i + 1)[0] : end;
				words.add(new Word(parts.get(i), wStart, Math.max(wStart + 80L, wEnd)));
			}
			return List.copyOf(words);
		}
		String plain = STRIP_WORD.matcher(raw).replaceAll("").replaceAll("\\s+", " ").strip();
		if (plain.isEmpty()) {
			return List.of();
		}
		String[] split = plain.split("\\s+");
		long span = Math.min(Math.max(end - start, 400L), 6000L);
		span = Math.max(span - 250L, 400L);
		int total = 0;
		for (String w : split) {
			total += w.length() + 1;
		}
		List<Word> words = new ArrayList<>(split.length);
		long cursor = start;
		for (String w : split) {
			long len = Math.max(120L, span * (w.length() + 1) / Math.max(1, total));
			words.add(new Word(w, cursor, cursor + len));
			cursor += len;
		}
		return List.copyOf(words);
	}

	private static long stamp(String min, String sec, String frac) {
		long ms = Long.parseLong(min) * 60_000L + Long.parseLong(sec) * 1000L;
		if (frac == null || frac.isEmpty()) {
			return ms;
		}
		String f = frac.length() == 1 ? frac + "00" : (frac.length() == 2 ? frac + "0" : frac.substring(0, Math.min(3, frac.length())));
		return ms + Long.parseLong(f);
	}
}
