package dev.yamusic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Fetches timed LRC: Yandex Music first, then LRCLIB. */
final class LyricsClient {
	private static final String SIGN_KEY = "p93jhgh689SBReK6ghtw62";
	private static final HttpClient HTTP = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(8))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private LyricsClient() {
	}

	private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("YaMusic");

	static SyncedLyrics fetch(YandexApi api, String trackId, String title, String artist, long durationMs)
		throws Exception {
		// Non-Yandex ids: Spotify / SoundCloud — LRCLIB only.
		boolean externalId = trackId != null && (
			trackId.startsWith("spotify:")
				|| trackId.startsWith("soundcloud:")
				|| trackId.length() == 22
				|| YaMusic.PLAYER.usingSoundCloud()
				|| YaMusic.PLAYER.usingSpotify()
		);
		if (!externalId) {
			SyncedLyrics fromYandex = fromYandex(api, trackId, durationMs);
			if (fromYandex != null && !fromYandex.empty()) {
				LOG.info("Yandex lyrics: {} lines", fromYandex.lines.size());
				return fromYandex;
			}
		}
		SyncedLyrics fromLib = fromLrclib(title, artist, durationMs);
		if (fromLib != null && !fromLib.empty()) {
			LOG.info("LRCLIB lyrics: {} lines", fromLib.lines.size());
		} else {
			LOG.info("No lyrics found for {} — {}", artist, title);
		}
		return fromLib == null ? new SyncedLyrics(java.util.List.of()) : fromLib;
	}

	private static SyncedLyrics fromYandex(YandexApi api, String trackId, long durationMs) {
		if (api == null || trackId == null || trackId.isBlank()) {
			return null;
		}
		try {
			String lrc = api.downloadLyricsLrc(trackId);
			if (lrc == null || lrc.isBlank()) {
				return null;
			}
			return SyncedLyrics.parse(lrc, durationMs);
		} catch (Exception ignored) {
			return null;
		}
	}

	private static SyncedLyrics fromLrclib(String title, String artist, long durationMs) {
		String cleanTitle = cleanTitle(title);
		String cleanArtist = artist == null || artist.isBlank() ? "" : artist.split("[,&;]")[0].strip();
		try {
			StringBuilder url = new StringBuilder("https://lrclib.net/api/get?track_name=")
				.append(enc(cleanTitle));
			if (!cleanArtist.isEmpty()) {
				url.append("&artist_name=").append(enc(cleanArtist));
			}
			if (durationMs > 0L) {
				url.append("&duration=").append(durationMs / 1000L);
			}
			JsonObject hit = getJsonObject(url.toString());
			if (hit != null && hasSynced(hit)) {
				return SyncedLyrics.parse(hit.get("syncedLyrics").getAsString(), durationMs);
			}
			String q = (cleanArtist + " " + cleanTitle).strip();
			HttpRequest search = HttpRequest.newBuilder(URI.create("https://lrclib.net/api/search?q=" + enc(q)))
				.timeout(Duration.ofSeconds(8))
				.header("User-Agent", "YaMusic Minecraft mod")
				.GET()
				.build();
			HttpResponse<String> res = HTTP.send(search, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (res.statusCode() / 100 != 2) {
				return new SyncedLyrics(java.util.List.of());
			}
			var arr = JsonParser.parseString(res.body());
			if (!arr.isJsonArray()) {
				return new SyncedLyrics(java.util.List.of());
			}
			for (var el : arr.getAsJsonArray()) {
				if (!el.isJsonObject()) {
					continue;
				}
				JsonObject o = el.getAsJsonObject();
				if (hasSynced(o)) {
					return SyncedLyrics.parse(o.get("syncedLyrics").getAsString(), durationMs);
				}
			}
		} catch (Exception ignored) {
		}
		return new SyncedLyrics(java.util.List.of());
	}

	static String sign(String trackId, long timestamp) throws Exception {
		String id = trackId.contains(":") ? trackId.substring(0, trackId.indexOf(':')) : trackId;
		String message = id + timestamp;
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(SIGN_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		return Base64.getEncoder().encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
	}

	private static boolean hasSynced(JsonObject o) {
		return o.has("syncedLyrics") && !o.get("syncedLyrics").isJsonNull()
			&& !o.get("syncedLyrics").getAsString().isBlank();
	}

	private static JsonObject getJsonObject(String url) throws Exception {
		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(8))
			.header("User-Agent", "YaMusic Minecraft mod")
			.GET()
			.build();
		HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (res.statusCode() / 100 != 2) {
			return null;
		}
		var el = JsonParser.parseString(res.body());
		return el.isJsonObject() ? el.getAsJsonObject() : null;
	}

	private static String cleanTitle(String title) {
		if (title == null) {
			return "";
		}
		return title
			.replaceAll("(?i)\\s*[\\(\\[][^)\\]]*(feat|ft\\.|remaster|live|version|edit)[^)\\]]*[\\)\\]]", "")
			.replaceAll("(?i)\\s+-\\s+(remaster|live|single|radio|bonus).*$", "")
			.strip();
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	static String cacheKey(String trackId, String title, String artist, long durationMs) {
		return (trackId == null ? "" : trackId) + '\0' + title + '\0' + artist + '\0' + durationMs;
	}
}
