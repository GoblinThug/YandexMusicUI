package dev.yamusic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SoundCloud via the same api-v2 the website uses — no developer app, no OAuth.
 * Client ID is discovered from SoundCloud web assets (like Yandex baked-in client).
 * Likes are stored locally in the mod config.
 */
final class SoundCloudApi {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private static final String API = "https://api-v2.soundcloud.com";
	private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
	private static final Pattern SCRIPT_SRC = Pattern.compile(
		"https://a-v2\\.sndcdn\\.com/assets/[^\"']+\\.js"
	);
	private static final Pattern CLIENT_ID_PAT = Pattern.compile(
		"client_id\\s*[:=]\\s*\"([A-Za-z0-9]{16,})\""
	);
	private static final Path LIKES_FILE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-soundcloud-likes.txt");
	private static final Path CLIENT_CACHE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-soundcloud-guest.txt");
	private static final HttpClient HTTP = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(30))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private final Set<String> likedIds = ConcurrentHashMap.newKeySet();
	private final String anonymousId = UUID.randomUUID().toString();
	private volatile String clientId = "";
	private volatile String accountName = "SoundCloud";
	private volatile boolean ready;

	SoundCloudApi() {
		loadLocalLikes();
		loadCachedClientId();
	}

	boolean hasCredentials() {
		return true;
	}

	boolean hasClientId() {
		return clientId != null && !clientId.isBlank();
	}

	String clientId() {
		return clientId == null ? "" : clientId;
	}

	boolean loggedIn() {
		return ready && hasClientId();
	}

	String accountName() {
		return accountName;
	}

	boolean isLiked(String trackId) {
		return trackId != null && likedIds.contains(stripId(trackId));
	}

	void logout() {
		ready = false;
		accountName = "SoundCloud";
		// Keep guest client_id + local likes — «logout» just returns to auth screen.
	}

	void cancelLogin() {
		// No browser OAuth.
	}

	/** Instant «login»: discover website client_id, no app registration. */
	boolean beginBrowserLogin() throws Exception {
		ensureClientId(true);
		ready = true;
		accountName = "гость";
		return true;
	}

	void verify() throws IOException, InterruptedException {
		ensureClientId(false);
		ready = true;
		if (accountName == null || accountName.isBlank()) {
			accountName = "гость";
		}
	}

	void setLiked(String trackId, boolean like) throws IOException {
		String id = stripId(trackId);
		if (id.isEmpty()) {
			return;
		}
		if (like) {
			likedIds.add(id);
		} else {
			likedIds.remove(id);
		}
		saveLocalLikes();
	}

	void dislike(String trackId) throws IOException {
		setLiked(trackId, false);
	}

	List<YandexApi.Track> likedTracks() throws IOException, InterruptedException {
		ensureClientId(false);
		List<YandexApi.Track> out = new ArrayList<>();
		if (!likedIds.isEmpty()) {
			List<String> ids = new ArrayList<>(likedIds);
			for (int i = 0; i < ids.size() && out.size() < 200; i += 40) {
				List<String> chunk = ids.subList(i, Math.min(i + 40, ids.size()));
				String joined = String.join(",", chunk);
				JsonObject page = getJson(API + "/tracks?ids=" + enc(joined) + "&client_id=" + enc(clientId));
				out.addAll(parseTrackCollection(page));
			}
			if (!out.isEmpty()) {
				return out;
			}
		}
		// Empty local likes → popular tracks as a starter library.
		return discoverTracks(40);
	}

	List<YandexApi.Track> searchTracks(String query, int limit) throws IOException, InterruptedException {
		ensureClientId(false);
		if (query == null || query.isBlank()) {
			return List.of();
		}
		int n = Math.clamp(limit, 1, 40);
		JsonObject page = getJson(API + "/search/tracks?q=" + enc(query.strip())
			+ "&limit=" + n
			+ "&linked_partitioning=1"
			+ "&client_id=" + enc(clientId));
		return parseTrackCollection(page);
	}

	YandexApi.WaveBatch startWave(List<String> avoidIds) throws IOException, InterruptedException {
		ensureClientId(false);
		String seed = "";
		if (avoidIds != null && !avoidIds.isEmpty()) {
			seed = stripId(avoidIds.get(avoidIds.size() - 1));
		}
		if (seed.isEmpty() && !likedIds.isEmpty()) {
			seed = likedIds.iterator().next();
		}
		List<YandexApi.Track> tracks = new ArrayList<>();
		if (!seed.isEmpty()) {
			try {
				JsonObject page = getJson(API + "/tracks/" + enc(seed)
					+ "/related?limit=20&linked_partitioning=1&client_id=" + enc(clientId));
				for (YandexApi.Track t : parseTrackCollection(page)) {
					if (avoidIds == null || (!avoidIds.contains(t.id()) && !avoidIds.contains(t.fullId()))) {
						tracks.add(t);
					}
				}
			} catch (IOException e) {
				LOG.info("SoundCloud related unavailable ({})", e.getMessage());
			}
		}
		if (tracks.isEmpty()) {
			tracks.addAll(discoverTracks(20));
		}
		return new YandexApi.WaveBatch("soundcloud-wave", "batch", List.copyOf(tracks));
	}

	YandexApi.WaveBatch moreWave(String sessionId, List<String> played) throws IOException, InterruptedException {
		return startWave(played);
	}

	byte[] downloadCover(String coverUrl) throws IOException, InterruptedException {
		if (coverUrl == null || coverUrl.isBlank()) {
			return null;
		}
		HttpResponse<byte[]> r = HTTP.send(get(coverUrl), HttpResponse.BodyHandlers.ofByteArray());
		return r.statusCode() >= 200 && r.statusCode() < 300 ? r.body() : null;
	}

	/** Permalink for LavaPlayer (handles AAC HLS). */
	String permalink(String trackId) throws IOException, InterruptedException {
		ensureClientId(false);
		String id = stripId(trackId);
		JsonObject track = getJson(API + "/tracks/" + enc(id) + "?client_id=" + enc(clientId));
		String url = str(track, "permalink_url");
		if (url.isEmpty()) {
			url = "https://api.soundcloud.com/tracks/" + id;
		}
		return url;
	}

	/**
	 * Download playable audio for a track. Modern SoundCloud is HLS AAC +
	 * {@code track_authorization}; older tracks may still offer progressive MP3.
	 */
	byte[] downloadAudio(String trackId) throws IOException, InterruptedException {
		ensureClientId(false);
		String id = stripId(trackId);
		if (id.isEmpty()) {
			throw new IOException("Пустой id трека SoundCloud");
		}
		JsonObject track = getJson(API + "/tracks/" + enc(id) + "?client_id=" + enc(clientId));
		String auth = str(track, "track_authorization");

		String progressive = pickTranscodingUrl(track, "progressive", "audio/mpeg");
		if (progressive.isEmpty()) {
			progressive = pickTranscodingUrl(track, "progressive", "audio/");
		}
		if (!progressive.isEmpty()) {
			JsonObject resolved = getJson(mediaLookupUrl(progressive, auth));
			String fileUrl = str(resolved, "url");
			if (!fileUrl.isEmpty()) {
				LOG.info("SoundCloud progressive download for {}", id);
				return downloadBytes(fileUrl);
			}
		}

		String hls = pickTranscodingUrl(track, "hls", "audio/mp4");
		if (hls.isEmpty()) {
			hls = pickTranscodingUrl(track, "hls", "audio/mpeg");
		}
		if (hls.isEmpty()) {
			hls = pickTranscodingUrl(track, "hls", "audio/");
		}
		if (hls.isEmpty()) {
			throw new IOException("SoundCloud: нет доступного аудиопотока");
		}
		JsonObject resolved = getJson(mediaLookupUrl(hls, auth));
		String playlistUrl = str(resolved, "url");
		if (playlistUrl.isEmpty()) {
			throw new IOException("SoundCloud: пустой HLS url");
		}
		LOG.info("SoundCloud HLS AAC download for {}", id);
		return downloadHlsToMp4(playlistUrl);
	}

	/** @deprecated use {@link #downloadAudio(String)} */
	byte[] downloadProgressiveMp3(String trackId) throws IOException, InterruptedException {
		return downloadAudio(trackId);
	}

	private static String pickTranscodingUrl(JsonObject track, String protocol, String mimePrefix) {
		if (track == null || !track.has("media") || !track.get("media").isJsonObject()) {
			return "";
		}
		JsonObject media = track.getAsJsonObject("media");
		if (!media.has("transcodings") || !media.get("transcodings").isJsonArray()) {
			return "";
		}
		for (JsonElement el : media.getAsJsonArray("transcodings")) {
			if (!el.isJsonObject()) {
				continue;
			}
			JsonObject t = el.getAsJsonObject();
			String proto = "";
			String mime = "";
			if (t.has("format") && t.get("format").isJsonObject()) {
				JsonObject fmt = t.getAsJsonObject("format");
				proto = str(fmt, "protocol");
				mime = str(fmt, "mime_type");
			}
			String url = str(t, "url");
			if (url.isEmpty()) {
				continue;
			}
			if (protocol.equals(proto) && mime.startsWith(mimePrefix)) {
				return url;
			}
		}
		return "";
	}

	private String mediaLookupUrl(String base, String trackAuthorization) {
		String u = base;
		if (!u.contains("client_id=")) {
			u += (u.contains("?") ? "&" : "?") + "client_id=" + enc(clientId);
		}
		if (trackAuthorization != null && !trackAuthorization.isBlank() && !u.contains("track_authorization=")) {
			u += "&track_authorization=" + enc(trackAuthorization);
		}
		return u;
	}

	private byte[] downloadHlsToMp4(String playlistUrl) throws IOException, InterruptedException {
		String playlist = new String(downloadBytes(playlistUrl), StandardCharsets.UTF_8);
		String init = null;
		List<String> segments = new ArrayList<>();
		Pattern mapUri = Pattern.compile("URI=\"([^\"]+)\"");
		for (String raw : playlist.split("\n")) {
			String line = raw.strip();
			if (line.startsWith("#EXT-X-MAP:")) {
				Matcher map = mapUri.matcher(line);
				if (map.find()) {
					init = map.group(1);
				}
			} else if (!line.isEmpty() && !line.startsWith("#")) {
				segments.add(line);
			}
		}
		if (segments.isEmpty()) {
			throw new IOException("SoundCloud: пустой HLS playlist");
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(256_000, segments.size() * 120_000));
		if (init != null && !init.isBlank()) {
			out.write(downloadBytes(absUrl(playlistUrl, init)));
		}
		for (String seg : segments) {
			out.write(downloadBytes(absUrl(playlistUrl, seg)));
		}
		byte[] body = out.toByteArray();
		if (body.length < 64) {
			throw new IOException("SoundCloud: пустой AAC поток");
		}
		return body;
	}

	private static String absUrl(String playlistUrl, String ref) {
		if (ref.startsWith("http://") || ref.startsWith("https://")) {
			return ref;
		}
		int slash = playlistUrl.lastIndexOf('/');
		String base = slash >= 0 ? playlistUrl.substring(0, slash + 1) : playlistUrl;
		return base + ref;
	}

	private byte[] downloadBytes(String url) throws IOException, InterruptedException {
		HttpResponse<byte[]> r = HTTP.send(get(url), HttpResponse.BodyHandlers.ofByteArray());
		if (r.statusCode() >= 400) {
			throw new IOException("SoundCloud download HTTP " + r.statusCode());
		}
		byte[] body = r.body();
		if (body == null || body.length < 16) {
			throw new IOException("SoundCloud: пустой аудиоответ");
		}
		return body;
	}

	private List<YandexApi.Track> discoverTracks(int limit) throws IOException, InterruptedException {
		int n = Math.clamp(limit, 1, 50);
		try {
			JsonObject page = getJson(API + "/featured_tracks/top/all-music?limit=" + n
				+ "&client_id=" + enc(clientId));
			List<YandexApi.Track> out = parseTrackCollection(page);
			if (!out.isEmpty()) {
				return out;
			}
		} catch (IOException e) {
			LOG.info("SoundCloud featured unavailable ({})", e.getMessage());
		}
		return searchTracks("lofi", n);
	}

	private synchronized void ensureClientId(boolean force) throws IOException, InterruptedException {
		if (hasClientId() && !force) {
			return;
		}
		String discovered = discoverClientId();
		if (discovered == null || discovered.isBlank()) {
			throw new IOException("Не удалось получить SoundCloud client_id — проверь интернет");
		}
		clientId = discovered;
		ready = true;
		try {
			Files.writeString(CLIENT_CACHE, clientId + System.lineSeparator());
		} catch (IOException ignored) {
		}
		LOG.info("SoundCloud guest client_id ready");
	}

	private String discoverClientId() throws IOException, InterruptedException {
		HttpResponse<String> home = HTTP.send(get("https://soundcloud.com"), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (home.statusCode() >= 400) {
			throw new IOException("soundcloud.com HTTP " + home.statusCode());
		}
		Matcher scripts = SCRIPT_SRC.matcher(home.body());
		List<String> urls = new ArrayList<>();
		while (scripts.find()) {
			urls.add(scripts.group());
		}
		for (int i = urls.size() - 1; i >= 0; i--) {
			try {
				HttpResponse<String> js = HTTP.send(get(urls.get(i)), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				if (js.statusCode() >= 400) {
					continue;
				}
				Matcher m = CLIENT_ID_PAT.matcher(js.body());
				if (m.find()) {
					return m.group(1);
				}
			} catch (IOException e) {
				LOG.debug("SoundCloud asset skip: {}", e.toString());
			}
		}
		return null;
	}

	private HttpRequest get(String url) {
		return HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(45))
			.header("User-Agent", UA)
			.header("Accept", "*/*")
			.header("Origin", "https://soundcloud.com")
			.header("Referer", "https://soundcloud.com")
			.header("Cookie", "sc_anonymous_id=" + anonymousId)
			.GET()
			.build();
	}

	private JsonObject getJson(String url) throws IOException, InterruptedException {
		HttpResponse<String> r = HTTP.send(get(url), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() == 401 || r.statusCode() == 403) {
			clientId = "";
			ensureClientId(true);
			r = HTTP.send(get(url.contains("client_id=")
				? url.replaceAll("client_id=[^&]+", "client_id=" + enc(clientId))
				: url + (url.contains("?") ? "&" : "?") + "client_id=" + enc(clientId)
			), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		if (r.statusCode() >= 400) {
			throw new IOException("SoundCloud HTTP " + r.statusCode() + " " + url);
		}
		JsonElement el = JsonParser.parseString(r.body());
		if (el.isJsonArray()) {
			JsonObject wrap = new JsonObject();
			wrap.add("collection", el.getAsJsonArray());
			return wrap;
		}
		return el.getAsJsonObject();
	}

	private List<YandexApi.Track> parseTrackCollection(JsonObject page) {
		List<YandexApi.Track> out = new ArrayList<>();
		JsonArray items;
		if (page.has("collection") && page.get("collection").isJsonArray()) {
			items = page.getAsJsonArray("collection");
		} else {
			return out;
		}
		for (JsonElement e : items) {
			if (!e.isJsonObject()) {
				continue;
			}
			JsonObject o = e.getAsJsonObject();
			if (o.has("track") && o.get("track").isJsonObject()) {
				o = o.getAsJsonObject("track");
			}
			YandexApi.Track t = parseTrack(o);
			if (t != null) {
				out.add(t);
			}
		}
		return out;
	}

	private static YandexApi.Track parseTrack(JsonObject track) {
		if (track == null || track.isJsonNull()) {
			return null;
		}
		String id = stripId(str(track, "id"));
		if (id.isEmpty()) {
			id = stripId(str(track, "urn"));
		}
		if (id.isEmpty()) {
			return null;
		}
		String title = str(track, "title");
		String artist = "";
		if (track.has("user") && track.get("user").isJsonObject()) {
			artist = str(track.getAsJsonObject("user"), "username");
		}
		long duration = track.has("duration") && !track.get("duration").isJsonNull()
			? track.get("duration").getAsLong()
			: 0L;
		String cover = str(track, "artwork_url");
		if (cover.isEmpty() && track.has("user") && track.get("user").isJsonObject()) {
			cover = str(track.getAsJsonObject("user"), "avatar_url");
		}
		if (!cover.isEmpty()) {
			cover = cover.replace("-large", "-t500x500").replace("-badge", "-t500x500");
		}
		return new YandexApi.Track(id, "soundcloud:tracks:" + id, title, artist, duration, cover);
	}

	private void loadCachedClientId() {
		try {
			if (Files.isRegularFile(CLIENT_CACHE)) {
				String s = Files.readString(CLIENT_CACHE).strip();
				if (!s.isEmpty() && !s.startsWith("#")) {
					clientId = s.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).findFirst().orElse("");
					if (hasClientId()) {
						ready = true;
						accountName = "гость";
					}
				}
			}
		} catch (IOException ignored) {
		}
	}

	private void loadLocalLikes() {
		try {
			if (!Files.isRegularFile(LIKES_FILE)) {
				return;
			}
			for (String line : Files.readAllLines(LIKES_FILE)) {
				String id = stripId(line.strip());
				if (!id.isEmpty()) {
					likedIds.add(id);
				}
			}
		} catch (IOException ignored) {
		}
	}

	private void saveLocalLikes() throws IOException {
		LinkedHashSet<String> ordered = new LinkedHashSet<>(likedIds);
		Files.writeString(LIKES_FILE, String.join(System.lineSeparator(), ordered) + System.lineSeparator());
	}

	static String stripId(String id) {
		if (id == null || id.isBlank()) {
			return "";
		}
		String s = id.strip();
		int i = s.lastIndexOf(':');
		return i >= 0 ? s.substring(i + 1) : s;
	}

	private static String str(JsonObject o, String key) {
		if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
			return "";
		}
		return o.get(key).getAsString();
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}
}
