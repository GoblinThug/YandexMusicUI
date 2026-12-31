package dev.yamusic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

final class YandexApi {
	private static final String API = "https://api.music.yandex.net";
	private static final String CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d";
	static final String OAUTH_URL =
		"https://oauth.yandex.ru/authorize?response_type=token&client_id=" + CLIENT_ID;
	private static final String CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300";
	private static final String SIGN_SALT = "XGRlBW9FXlekgbPrRHuSiA";
	private static final String WAVE_SEED = "user:onyourwave";
	private static final HttpClient HTTP = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(15))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private final AtomicInteger codeLogin = new AtomicInteger();
	private final Set<String> likedIds = ConcurrentHashMap.newKeySet();
	private volatile String token;
	private volatile String uid;
	private volatile String accountName = "";

	YandexApi(String token) {
		this.token = token == null || token.isBlank() ? null : token.strip();
	}

	boolean loggedIn() {
		return token != null && uid != null;
	}

	String token() {
		return token;
	}

	String accountName() {
		return accountName;
	}

	boolean isLiked(String trackId) {
		return trackId != null && likedIds.contains(trackId);
	}

	void logout() {
		cancelCodeLogin();
		token = null;
		uid = null;
		accountName = "";
		likedIds.clear();
	}

	record DeviceCode(String userCode, String url, long expiresAtMs) {}

	record Track(String id, String fullId, String title, String artist, long durationMs, String coverUrl) {}

	record WaveBatch(String sessionId, String batchId, List<Track> tracks) {}

	void verify() throws IOException, InterruptedException {
		if (token == null) {
			throw new IOException("no token");
		}
		JsonObject account = getResult(API + "/account/status").getAsJsonObject("account");
		uid = str(account, "uid");
		if (uid.isEmpty()) {
			uid = String.valueOf(account.get("uid").getAsLong());
		}
		String login = str(account, "login");
		String name = str(account, "displayName");
		accountName = !name.isEmpty() ? name : (!login.isEmpty() ? login : uid);
		refreshLikedIds();
	}

	void refreshLikedIds() throws IOException, InterruptedException {
		JsonObject library = getResult(API + "/users/" + uid + "/likes/tracks").getAsJsonObject("library");
		Set<String> next = new HashSet<>();
		for (JsonElement e : library.getAsJsonArray("tracks")) {
			if (e.isJsonObject() && e.getAsJsonObject().has("id")) {
				next.add(e.getAsJsonObject().get("id").getAsString());
			}
		}
		likedIds.clear();
		likedIds.addAll(next);
	}

	void setLiked(String trackId, boolean like) throws IOException, InterruptedException {
		String path = like ? "/likes/tracks/add-multiple" : "/likes/tracks/remove";
		HttpRequest req = base(API + "/users/" + uid + path)
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString("track-ids=" + enc(trackId)))
			.build();
		send(req);
		if (like) {
			likedIds.add(trackId);
		} else {
			likedIds.remove(trackId);
		}
	}

	void dislike(String trackId) throws IOException, InterruptedException {
		HttpRequest req = base(API + "/users/" + uid + "/dislikes/tracks/add-multiple")
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString("track-ids=" + enc(trackId)))
			.build();
		send(req);
		likedIds.remove(trackId);
	}

	void setToken(String raw) throws IOException, InterruptedException {
		String extracted = extractToken(raw);
		if (extracted.isEmpty()) {
			throw new IOException("empty token");
		}
		String previous = token;
		token = extracted;
		try {
			verify();
		} catch (IOException | InterruptedException e) {
			token = previous;
			throw e;
		}
	}

	static String extractToken(String raw) {
		if (raw == null) {
			return "";
		}
		String s = raw.strip();
		int i = s.indexOf("access_token=");
		if (i >= 0) {
			s = s.substring(i + "access_token=".length());
			int amp = s.indexOf('&');
			if (amp >= 0) {
				s = s.substring(0, amp);
			}
		}
		return s.strip();
	}

	DeviceCode beginDeviceLogin() throws IOException, InterruptedException {
		cancelCodeLogin();
		int my = codeLogin.incrementAndGet();
		String deviceId = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
		JsonObject c = oauth(
			"/device/code",
			"client_id=" + CLIENT_ID + "&device_id=" + deviceId + "&device_name=" + enc("Minecraft (YaMusic)")
		);
		String deviceCode = str(c, "device_code");
		String userCode = str(c, "user_code");
		if (deviceCode.isEmpty() || userCode.isEmpty()) {
			throw new IOException("device code failed");
		}
		long expires = System.currentTimeMillis() + c.get("expires_in").getAsLong() * 1000L;
		long interval = Math.max(2L, c.has("interval") ? c.get("interval").getAsLong() : 5L) * 1000L;
		String url = str(c, "verification_url");
		if (url.isEmpty()) {
			url = "https://ya.ru/device";
		}
		DeviceCode shown = new DeviceCode(userCode, url, expires);
		Thread.ofVirtual().name("YaMusic device login").start(() -> pollDeviceToken(my, deviceCode, expires, interval));
		return shown;
	}

	void cancelCodeLogin() {
		codeLogin.incrementAndGet();
	}

	private void pollDeviceToken(int generation, String deviceCode, long expires, long intervalMs) {
		String body = "grant_type=device_code&code=" + enc(deviceCode)
			+ "&client_id=" + CLIENT_ID + "&client_secret=" + CLIENT_SECRET;
		long interval = intervalMs;
		try {
			while (System.currentTimeMillis() < expires) {
				Thread.sleep(interval);
				if (codeLogin.get() != generation) {
					return;
				}
				JsonObject r = oauth("/token", body);
				String access = str(r, "access_token");
				if (!access.isEmpty()) {
					setToken(access);
					return;
				}
				switch (str(r, "error")) {
					case "authorization_pending" -> {
					}
					case "slow_down" -> interval += 5000L;
					case "access_denied", "expired_token" -> {
						return;
					}
					default -> {
						return;
					}
				}
			}
		} catch (Exception ignored) {
		}
	}

	List<Track> likedTracks() throws IOException, InterruptedException {
		JsonObject library = getResult(API + "/users/" + uid + "/likes/tracks").getAsJsonObject("library");
		JsonArray arr = library.getAsJsonArray("tracks");
		List<JsonObject> liked = new ArrayList<>();
		for (JsonElement e : arr) {
			if (e.isJsonObject() && e.getAsJsonObject().has("id")) {
				liked.add(e.getAsJsonObject());
			}
		}
		boolean stamped = !liked.isEmpty() && liked.stream().allMatch(o -> !str(o, "timestamp").isEmpty());
		if (stamped) {
			liked.sort((a, b) -> str(b, "timestamp").compareTo(str(a, "timestamp")));
		}
		List<String> ids = new ArrayList<>();
		for (JsonObject o : liked) {
			String id = str(o, "id");
			String album = str(o, "albumId");
			ids.add(album.isEmpty() ? id : id + ":" + album);
		}
		return fetchTracks(ids);
	}

	WaveBatch startWave() throws IOException, InterruptedException {
		return startWave(null);
	}

	/** Fresh wave session; {@code avoidFullIds} steers rotor away from recent tracks. */
	WaveBatch startWave(List<String> avoidFullIds) throws IOException, InterruptedException {
		return openWaveSession(WAVE_SEED, avoidFullIds);
	}

	WaveBatch moreWave(String sessionId, List<String> playedFullIds) throws IOException, InterruptedException {
		JsonObject body = new JsonObject();
		JsonArray queue = new JsonArray();
		for (String id : playedFullIds) {
			queue.add(id);
		}
		body.add("queue", queue);
		try {
			JsonObject r = postJson(API + "/rotor/session/" + sessionId + "/tracks", body).getAsJsonObject("result");
			WaveBatch batch = readBatch(sessionId, r);
			if (!batch.tracks().isEmpty()) {
				return batch;
			}
		} catch (IOException ignored) {
		}
		return openWaveSession(WAVE_SEED, playedFullIds);
	}

	private WaveBatch openWaveSession(String seed, List<String> played) throws IOException, InterruptedException {
		JsonObject body = new JsonObject();
		JsonArray seeds = new JsonArray();
		seeds.add(seed);
		body.add("seeds", seeds);
		body.addProperty("includeTracksInResponse", true);
		if (played != null && !played.isEmpty()) {
			JsonArray queue = new JsonArray();
			for (String id : played) {
				queue.add(id);
			}
			body.add("queue", queue);
		}
		JsonObject r = postJson(API + "/rotor/session/new", body).getAsJsonObject("result");
		String sid = str(r, "radioSessionId");
		if (sid.isEmpty()) {
			throw new IOException("wave session failed");
		}
		return readBatch(sid, r);
	}

	private static WaveBatch readBatch(String sid, JsonObject r) {
		List<Track> out = new ArrayList<>();
		if (r.has("sequence") && r.get("sequence").isJsonArray()) {
			for (JsonElement e : r.getAsJsonArray("sequence")) {
				JsonObject o = e.getAsJsonObject();
				if (o.has("track") && o.get("track").isJsonObject()) {
					out.add(parseTrack(o.getAsJsonObject("track")));
				}
			}
		}
		return new WaveBatch(sid, str(r, "batchId"), out);
	}

	/** Search tracks by free-text query. */
	List<Track> searchTracks(String query, int limit) throws IOException, InterruptedException {
		if (token == null || query == null || query.isBlank()) {
			return List.of();
		}
		int perPage = Math.clamp(limit, 1, 40);
		JsonObject result = getResult(
			API + "/search?text=" + enc(query.strip()) + "&type=track&page=0&per-page=" + perPage + "&nocorrect=false"
		);
		List<Track> out = new ArrayList<>();
		if (!result.has("tracks") || !result.get("tracks").isJsonObject()) {
			return out;
		}
		JsonObject tracks = result.getAsJsonObject("tracks");
		if (!tracks.has("results") || !tracks.get("results").isJsonArray()) {
			return out;
		}
		for (JsonElement e : tracks.getAsJsonArray("results")) {
			if (!e.isJsonObject()) {
				continue;
			}
			out.add(parseTrack(e.getAsJsonObject()));
			if (out.size() >= perPage) {
				break;
			}
		}
		return out;
	}

	byte[] downloadTrack(String trackId) throws IOException, InterruptedException {
		JsonArray variants = getResultArray(API + "/tracks/" + trackId + "/download-info");
		JsonObject best = null;
		for (JsonElement e : variants) {
			JsonObject o = e.getAsJsonObject();
			if (!"mp3".equals(str(o, "codec"))) {
				continue;
			}
			boolean preview = o.has("preview") && o.get("preview").getAsBoolean();
			boolean bestPreview = best != null && best.has("preview") && best.get("preview").getAsBoolean();
			if (best == null
				|| (bestPreview && !preview)
				|| (preview == bestPreview && o.get("bitrateInKbps").getAsInt() > best.get("bitrateInKbps").getAsInt())) {
				best = o;
			}
		}
		if (best == null) {
			throw new IOException("no mp3");
		}
		if (best.has("preview") && best.get("preview").getAsBoolean()) {
			throw new IOException("preview only");
		}
		String infoUrl = str(best, "downloadInfoUrl") + "&format=json";
		JsonObject x = send(HttpRequest.newBuilder(URI.create(infoUrl)).timeout(Duration.ofSeconds(20)).GET().build());
		String host = str(x, "host");
		String path = str(x, "path");
		String ts = str(x, "ts");
		String s = str(x, "s");
		String sign = md5(SIGN_SALT + path.substring(1) + s);
		String url = "https://" + host + "/get-mp3/" + sign + "/" + ts + path;
		HttpResponse<byte[]> audio = HTTP.send(
			HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2)).GET().build(),
			HttpResponse.BodyHandlers.ofByteArray()
		);
		if (audio.statusCode() / 100 != 2 || audio.body().length < 1024) {
			throw new IOException("download failed: HTTP " + audio.statusCode());
		}
		return audio.body();
	}

	byte[] downloadCover(String coverUrl) throws IOException, InterruptedException {
		if (coverUrl == null || coverUrl.isBlank()) {
			return null;
		}
		HttpResponse<byte[]> r = HTTP.send(
			HttpRequest.newBuilder(URI.create(coverUrl)).timeout(Duration.ofSeconds(20)).GET().build(),
			HttpResponse.BodyHandlers.ofByteArray()
		);
		if (r.statusCode() / 100 != 2) {
			return null;
		}
		return r.body();
	}

	/** Timed lyrics in LRC format, or null when unavailable. */
	String downloadLyricsLrc(String trackId) throws IOException, InterruptedException {
		if (token == null || trackId == null || trackId.isBlank()) {
			return null;
		}
		String id = trackId.contains(":") ? trackId.substring(0, trackId.indexOf(':')) : trackId;
		long ts = System.currentTimeMillis() / 1000L;
		String sign;
		try {
			sign = LyricsClient.sign(id, ts);
		} catch (Exception e) {
			throw new IOException("lyrics sign failed", e);
		}
		String url = API + "/tracks/" + enc(id) + "/lyrics?format=LRC&timeStamp=" + ts + "&sign=" + enc(sign);
		JsonObject result;
		try {
			result = getResult(url);
		} catch (IOException e) {
			return null;
		}
		String download = str(result, "downloadUrl");
		if (download.isEmpty()) {
			return null;
		}
		HttpResponse<String> body = HTTP.send(
			HttpRequest.newBuilder(URI.create(download)).timeout(Duration.ofSeconds(15)).GET().build(),
			HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
		);
		if (body.statusCode() / 100 != 2) {
			return null;
		}
		String lrc = body.body();
		return lrc == null || lrc.isBlank() ? null : lrc;
	}

	private List<Track> fetchTracks(List<String> ids) throws IOException, InterruptedException {
		Map<String, Track> byId = new HashMap<>();
		for (int i = 0; i < ids.size(); i += 150) {
			List<String> chunk = ids.subList(i, Math.min(ids.size(), i + 150));
			HttpRequest req = base(API + "/tracks")
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString("track-ids=" + enc(String.join(",", chunk))))
				.build();
			JsonArray result = send(req).getAsJsonArray("result");
			for (JsonElement el : result) {
				if (el.isJsonObject() && el.getAsJsonObject().has("id")) {
					Track t = parseTrack(el.getAsJsonObject());
					byId.putIfAbsent(t.id(), t);
				}
			}
		}
		List<Track> out = new ArrayList<>();
		for (String id : ids) {
			int colon = id.indexOf(':');
			Track t = byId.get(colon < 0 ? id : id.substring(0, colon));
			if (t != null) {
				out.add(t);
			}
		}
		return out;
	}

	private static Track parseTrack(JsonObject t) {
		String id = idStr(t, "id");
		String title = str(t, "title");
		List<String> artists = new ArrayList<>();
		if (t.has("artists") && t.get("artists").isJsonArray()) {
			for (JsonElement a : t.getAsJsonArray("artists")) {
				if (a.isJsonObject()) {
					artists.add(str(a.getAsJsonObject(), "name"));
				}
			}
		}
		String albumId = "";
		if (t.has("albums") && t.get("albums").isJsonArray() && !t.getAsJsonArray("albums").isEmpty()) {
			JsonObject album = t.getAsJsonArray("albums").get(0).getAsJsonObject();
			albumId = idStr(album, "id");
		}
		long duration = t.has("durationMs") ? t.get("durationMs").getAsLong() : 0L;
		String cover = t.has("coverUri") && !t.get("coverUri").isJsonNull()
			? "https://" + t.get("coverUri").getAsString().replace("%%", "400x400")
			: null;
		String fullId = albumId.isEmpty() ? id : id + ":" + albumId;
		return new Track(id, fullId, title, String.join(", ", artists), duration, cover);
	}

	private static JsonObject oauth(String path, String form) throws IOException, InterruptedException {
		HttpRequest req = HttpRequest.newBuilder(URI.create("https://oauth.yandex.ru" + path))
			.timeout(Duration.ofSeconds(15))
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(form))
			.build();
		HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		try {
			return JsonParser.parseString(r.body()).getAsJsonObject();
		} catch (RuntimeException e) {
			throw new IOException("oauth.yandex.ru: HTTP " + r.statusCode());
		}
	}

	private HttpRequest.Builder base(String url) {
		return HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(20))
			.header("Authorization", "OAuth " + token)
			.header("X-Yandex-Music-Client", "YandexMusicAndroid/24023231")
			.header("User-Agent", "Yandex-Music-API");
	}

	private JsonObject send(HttpRequest req) throws IOException, InterruptedException {
		HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() == 401 || r.statusCode() == 403) {
			throw new IOException("HTTP " + r.statusCode());
		}
		if (r.statusCode() / 100 != 2) {
			throw new IOException("HTTP " + r.statusCode());
		}
		return JsonParser.parseString(r.body()).getAsJsonObject();
	}

	private JsonObject getResult(String url) throws IOException, InterruptedException {
		return send(base(url).GET().build()).getAsJsonObject("result");
	}

	private JsonArray getResultArray(String url) throws IOException, InterruptedException {
		return send(base(url).GET().build()).getAsJsonArray("result");
	}

	private JsonObject postJson(String url, JsonObject body) throws IOException, InterruptedException {
		return send(base(url)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body.toString()))
			.build());
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
	}

	/** Search returns numeric ids; likes/download use strings — accept both. */
	private static String idStr(JsonObject o, String k) {
		if (!o.has(k) || o.get(k).isJsonNull()) {
			return "";
		}
		JsonElement e = o.get(k);
		if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
			return Long.toString(e.getAsLong());
		}
		return e.getAsString();
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	private static String md5(String s) throws IOException {
		try {
			byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder();
			for (byte b : d) {
				sb.append(String.format(Locale.ROOT, "%02x", b));
			}
			return sb.toString();
		} catch (Exception e) {
			throw new IOException(e);
		}
	}
}
