package dev.yamusic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Spotify Web API + Connect control.
 * <p>
 * Spotify does not allow third-party apps to download full audio streams.
 * This client controls an open Spotify app (Premium) via Connect while the mod UI mirrors state.
 */
final class SpotifyApi {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private static final String AUTH = "https://accounts.spotify.com";
	private static final String API = "https://api.spotify.com/v1";
	private static final int REDIRECT_PORT = 4389;
	private static final String REDIRECT = "http://127.0.0.1:" + REDIRECT_PORT + "/callback";
	private static final String SCOPES = String.join(" ",
		"user-read-email",
		"user-read-private",
		"user-library-read",
		"user-library-modify",
		"user-read-playback-state",
		"user-modify-playback-state",
		"user-read-currently-playing",
		"user-top-read"
	);
	private static final Path CLIENT_FILE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-spotify-client.txt");
	private static final Path TOKEN_FILE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-spotify-token.txt");
	private static final HttpClient HTTP = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(15))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private final Set<String> likedIds = ConcurrentHashMap.newKeySet();
	private volatile String clientId = "";
	private volatile String accessToken;
	private volatile String refreshToken;
	private volatile long accessExpiresAtMs;
	private volatile String accountName = "";
	private volatile String deviceId;
	private volatile HttpServer loginServer;
	private volatile String pkceVerifier;
	private volatile CompletableFuture<Boolean> loginFuture;

	SpotifyApi() {
		loadClientId();
		loadTokens();
	}

	boolean hasClientId() {
		return clientId != null && !clientId.isBlank();
	}

	String clientId() {
		return clientId;
	}

	void setClientId(String id) throws IOException {
		clientId = id == null ? "" : id.strip();
		Files.writeString(CLIENT_FILE, clientId + System.lineSeparator()
			+ "# Создай приложение на https://developer.spotify.com/dashboard" + System.lineSeparator()
			+ "# Redirect URI: " + REDIRECT + System.lineSeparator());
	}

	boolean loggedIn() {
		return accessToken != null && !accessToken.isBlank();
	}

	String accountName() {
		return accountName;
	}

	boolean isLiked(String trackId) {
		return trackId != null && likedIds.contains(trackId);
	}

	void logout() {
		cancelLogin();
		accessToken = null;
		refreshToken = null;
		accessExpiresAtMs = 0L;
		accountName = "";
		deviceId = null;
		likedIds.clear();
		try {
			Files.deleteIfExists(TOKEN_FILE);
		} catch (IOException ignored) {
		}
	}

	void cancelLogin() {
		CompletableFuture<Boolean> f = loginFuture;
		if (f != null) {
			f.cancel(true);
		}
		HttpServer s = loginServer;
		loginServer = null;
		if (s != null) {
			s.stop(0);
		}
	}

	/** Opens browser OAuth (PKCE). Blocks until done or timeout. */
	boolean beginBrowserLogin() throws Exception {
		if (!hasClientId()) {
			throw new IOException("Укажи Spotify Client ID в настройках");
		}
		cancelLogin();
		pkceVerifier = pkceVerifier();
		String challenge = pkceChallenge(pkceVerifier);
		String state = randomUrlSafe(16);
		CompletableFuture<String> codeFuture = new CompletableFuture<>();
		loginServer = HttpServer.create(new InetSocketAddress("127.0.0.1", REDIRECT_PORT), 0);
		loginServer.createContext("/callback", exchange -> {
			try {
				String query = exchange.getRequestURI().getRawQuery();
				String code = queryParam(query, "code");
				String err = queryParam(query, "error");
				String gotState = queryParam(query, "state");
				byte[] body;
				if (err != null || code == null || !state.equals(gotState)) {
					body = "<html><body><h2>Вход не удался</h2><p>Можно закрыть окно.</p></body></html>"
						.getBytes(StandardCharsets.UTF_8);
					exchange.sendResponseHeaders(400, body.length);
					try (OutputStream os = exchange.getResponseBody()) {
						os.write(body);
					}
					codeFuture.completeExceptionally(new IOException(err == null ? "no code" : err));
				} else {
					body = "<html><body style='font-family:sans-serif'><h2>Spotify подключён</h2><p>Вернись в Minecraft.</p></body></html>"
						.getBytes(StandardCharsets.UTF_8);
					exchange.sendResponseHeaders(200, body.length);
					try (OutputStream os = exchange.getResponseBody()) {
						os.write(body);
					}
					codeFuture.complete(code);
				}
			} catch (Exception e) {
				codeFuture.completeExceptionally(e);
			}
		});
		loginServer.start();
		String url = AUTH + "/authorize?client_id=" + enc(clientId)
			+ "&response_type=code"
			+ "&redirect_uri=" + enc(REDIRECT)
			+ "&scope=" + enc(SCOPES)
			+ "&code_challenge_method=S256"
			+ "&code_challenge=" + enc(challenge)
			+ "&state=" + enc(state);
		Util.openUrl(url);
		loginFuture = new CompletableFuture<>();
		try {
			String code = codeFuture.get(3, TimeUnit.MINUTES);
			exchangeCode(code);
			verify();
			loginFuture.complete(true);
			return true;
		} finally {
			cancelLogin();
		}
	}

	void verify() throws IOException, InterruptedException {
		ensureToken();
		JsonObject me = getJson(API + "/me");
		String name = str(me, "display_name");
		String id = str(me, "id");
		accountName = !name.isEmpty() ? name : id;
		refreshLikedIds();
		refreshDevice();
	}

	void refreshLikedIds() throws IOException, InterruptedException {
		ensureToken();
		Set<String> next = new HashSet<>();
		String url = API + "/me/tracks?limit=50";
		while (url != null && next.size() < 500) {
			JsonObject page = getJson(url);
			JsonArray items = page.has("items") ? page.getAsJsonArray("items") : new JsonArray();
			for (JsonElement e : items) {
				if (!e.isJsonObject()) {
					continue;
				}
				JsonObject track = e.getAsJsonObject().getAsJsonObject("track");
				if (track != null) {
					String id = str(track, "id");
					if (!id.isEmpty()) {
						next.add(id);
					}
				}
			}
			url = page.has("next") && !page.get("next").isJsonNull() ? page.get("next").getAsString() : null;
		}
		likedIds.clear();
		likedIds.addAll(next);
	}

	void setLiked(String trackId, boolean like) throws IOException, InterruptedException {
		ensureToken();
		HttpRequest.Builder b = auth(API + "/me/tracks?ids=" + enc(trackId));
		HttpRequest req = like
			? b.PUT(HttpRequest.BodyPublishers.ofString("")).build()
			: b.DELETE().build();
		send(req);
		if (like) {
			likedIds.add(trackId);
		} else {
			likedIds.remove(trackId);
		}
	}

	/** Spotify has no dislike API — skip + optional unlike. */
	void dislike(String trackId) throws IOException, InterruptedException {
		if (isLiked(trackId)) {
			setLiked(trackId, false);
		}
	}

	List<YandexApi.Track> likedTracks() throws IOException, InterruptedException {
		ensureToken();
		List<YandexApi.Track> out = new ArrayList<>();
		String url = API + "/me/tracks?limit=50";
		while (url != null && out.size() < 200) {
			JsonObject page = getJson(url);
			JsonArray items = page.has("items") ? page.getAsJsonArray("items") : new JsonArray();
			for (JsonElement e : items) {
				if (!e.isJsonObject()) {
					continue;
				}
				JsonObject track = e.getAsJsonObject().getAsJsonObject("track");
				YandexApi.Track t = parseTrack(track);
				if (t != null) {
					out.add(t);
				}
			}
			url = page.has("next") && !page.get("next").isJsonNull() ? page.get("next").getAsString() : null;
		}
		return out;
	}

	List<YandexApi.Track> searchTracks(String query, int limit) throws IOException, InterruptedException {
		ensureToken();
		if (query == null || query.isBlank()) {
			return List.of();
		}
		int n = Math.clamp(limit, 1, 40);
		JsonObject r = getJson(API + "/search?type=track&limit=" + n + "&q=" + enc(query.strip()));
		List<YandexApi.Track> out = new ArrayList<>();
		if (!r.has("tracks") || !r.get("tracks").isJsonObject()) {
			return out;
		}
		JsonArray items = r.getAsJsonObject("tracks").getAsJsonArray("items");
		for (JsonElement e : items) {
			YandexApi.Track t = parseTrack(e.getAsJsonObject());
			if (t != null) {
				out.add(t);
			}
		}
		return out;
	}

	/** Radio-like batch: recommendations if available, else top tracks / related. */
	YandexApi.WaveBatch startWave(List<String> avoidIds) throws IOException, InterruptedException {
		ensureToken();
		List<YandexApi.Track> tracks = new ArrayList<>();
		String seed = avoidIds != null && !avoidIds.isEmpty()
			? stripUri(avoidIds.get(avoidIds.size() - 1))
			: "";
		if (seed.isEmpty() && !likedIds.isEmpty()) {
			seed = likedIds.iterator().next();
		}
		try {
			if (!seed.isEmpty()) {
				JsonObject rec = getJson(API + "/recommendations?limit=20&seed_tracks=" + enc(seed));
				if (rec.has("tracks")) {
					for (JsonElement e : rec.getAsJsonArray("tracks")) {
						YandexApi.Track t = parseTrack(e.getAsJsonObject());
						if (t != null && (avoidIds == null || !avoidIds.contains(t.fullId()))) {
							tracks.add(t);
						}
					}
				}
			}
		} catch (IOException e) {
			LOG.info("Spotify recommendations unavailable, using top tracks ({})", e.getMessage());
		}
		if (tracks.isEmpty()) {
			JsonObject top = getJson(API + "/me/top/tracks?limit=20&time_range=medium_term");
			if (top.has("items")) {
				for (JsonElement e : top.getAsJsonArray("items")) {
					YandexApi.Track t = parseTrack(e.getAsJsonObject());
					if (t != null) {
						tracks.add(t);
					}
				}
			}
		}
		if (tracks.isEmpty()) {
			tracks.addAll(likedTracks());
		}
		return new YandexApi.WaveBatch("spotify-wave", "batch", List.copyOf(tracks));
	}

	YandexApi.WaveBatch moreWave(String sessionId, List<String> played) throws IOException, InterruptedException {
		return startWave(played);
	}

	byte[] downloadCover(String coverUrl) throws IOException, InterruptedException {
		if (coverUrl == null || coverUrl.isBlank()) {
			return null;
		}
		HttpResponse<byte[]> r = HTTP.send(
			HttpRequest.newBuilder(URI.create(coverUrl)).timeout(Duration.ofSeconds(15)).GET().build(),
			HttpResponse.BodyHandlers.ofByteArray()
		);
		return r.statusCode() >= 200 && r.statusCode() < 300 ? r.body() : null;
	}

	void playTrack(String trackId) throws IOException, InterruptedException {
		ensureToken();
		refreshDevice();
		JsonObject body = new JsonObject();
		JsonArray uris = new JsonArray();
		uris.add("spotify:track:" + stripUri(trackId));
		body.add("uris", uris);
		HttpRequest.Builder b = auth(API + "/me/player/play" + (deviceId == null || deviceId.isBlank() ? "" : ("?device_id=" + enc(deviceId))))
			.header("Content-Type", "application/json")
			.PUT(HttpRequest.BodyPublishers.ofString(body.toString()));
		int code = sendCode(b.build());
		if (code == 404 || code == 403) {
			throw new IOException("Открой Spotify на ПК/телефоне (Premium) и выбери устройство");
		}
		if (code >= 400) {
			throw new IOException("Spotify play HTTP " + code);
		}
	}

	void pause() throws IOException, InterruptedException {
		ensureToken();
		sendCode(auth(API + "/me/player/pause").PUT(HttpRequest.BodyPublishers.noBody()).build());
	}

	void resume() throws IOException, InterruptedException {
		ensureToken();
		sendCode(auth(API + "/me/player/play").PUT(HttpRequest.BodyPublishers.noBody()).build());
	}

	void seek(long ms) throws IOException, InterruptedException {
		ensureToken();
		sendCode(auth(API + "/me/player/seek?position_ms=" + Math.max(0L, ms))
			.PUT(HttpRequest.BodyPublishers.noBody()).build());
	}

	void setVolumePercent(int percent) throws IOException, InterruptedException {
		ensureToken();
		int p = Math.clamp(percent, 0, 100);
		sendCode(auth(API + "/me/player/volume?volume_percent=" + p)
			.PUT(HttpRequest.BodyPublishers.noBody()).build());
	}

	record Playback(boolean playing, long positionMs, long durationMs, String trackId, String title, String artist) {}

	Playback currentlyPlaying() throws IOException, InterruptedException {
		ensureToken();
		HttpResponse<String> r = HTTP.send(
			auth(API + "/me/player/currently-playing").GET().build(),
			HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
		);
		if (r.statusCode() == 204 || r.body() == null || r.body().isBlank()) {
			return new Playback(false, 0L, 0L, "", "", "");
		}
		if (r.statusCode() >= 400) {
			throw new IOException("currently-playing HTTP " + r.statusCode());
		}
		JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
		boolean playing = o.has("is_playing") && o.get("is_playing").getAsBoolean();
		long pos = o.has("progress_ms") ? o.get("progress_ms").getAsLong() : 0L;
		JsonObject item = o.has("item") && o.get("item").isJsonObject() ? o.getAsJsonObject("item") : null;
		if (item == null) {
			return new Playback(playing, pos, 0L, "", "", "");
		}
		YandexApi.Track t = parseTrack(item);
		long dur = t == null ? 0L : t.durationMs();
		return new Playback(playing, pos, dur, t == null ? "" : t.id(), t == null ? "" : t.title(), t == null ? "" : t.artist());
	}

	private void refreshDevice() throws IOException, InterruptedException {
		JsonObject r = getJson(API + "/me/player/devices");
		if (!r.has("devices")) {
			return;
		}
		String active = null;
		String any = null;
		for (JsonElement e : r.getAsJsonArray("devices")) {
			JsonObject d = e.getAsJsonObject();
			String id = str(d, "id");
			if (id.isEmpty()) {
				continue;
			}
			if (any == null) {
				any = id;
			}
			if (d.has("is_active") && d.get("is_active").getAsBoolean()) {
				active = id;
			}
		}
		deviceId = active != null ? active : any;
	}

	private void exchangeCode(String code) throws IOException, InterruptedException {
		String body = "grant_type=authorization_code"
			+ "&code=" + enc(code)
			+ "&redirect_uri=" + enc(REDIRECT)
			+ "&client_id=" + enc(clientId)
			+ "&code_verifier=" + enc(pkceVerifier);
		HttpRequest req = HttpRequest.newBuilder(URI.create(AUTH + "/api/token"))
			.timeout(Duration.ofSeconds(20))
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() >= 400) {
			throw new IOException("token exchange HTTP " + r.statusCode() + ": " + r.body());
		}
		applyTokenJson(JsonParser.parseString(r.body()).getAsJsonObject());
		saveTokens();
	}

	private void ensureToken() throws IOException, InterruptedException {
		if (accessToken == null) {
			throw new IOException("Нужен вход в Spotify");
		}
		if (System.currentTimeMillis() < accessExpiresAtMs - 30_000L) {
			return;
		}
		if (refreshToken == null || refreshToken.isBlank()) {
			throw new IOException("Сессия Spotify истекла — войди снова");
		}
		String body = "grant_type=refresh_token"
			+ "&refresh_token=" + enc(refreshToken)
			+ "&client_id=" + enc(clientId);
		HttpRequest req = HttpRequest.newBuilder(URI.create(AUTH + "/api/token"))
			.timeout(Duration.ofSeconds(20))
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() >= 400) {
			throw new IOException("refresh HTTP " + r.statusCode());
		}
		applyTokenJson(JsonParser.parseString(r.body()).getAsJsonObject());
		saveTokens();
	}

	private void applyTokenJson(JsonObject o) {
		if (o.has("access_token")) {
			accessToken = o.get("access_token").getAsString();
		}
		if (o.has("refresh_token")) {
			refreshToken = o.get("refresh_token").getAsString();
		}
		int expires = o.has("expires_in") ? o.get("expires_in").getAsInt() : 3600;
		accessExpiresAtMs = System.currentTimeMillis() + expires * 1000L;
	}

	private HttpRequest.Builder auth(String url) throws IOException, InterruptedException {
		ensureToken();
		return HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(20))
			.header("Authorization", "Bearer " + accessToken);
	}

	private JsonObject getJson(String url) throws IOException, InterruptedException {
		HttpResponse<String> r = HTTP.send(auth(url).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() >= 400) {
			throw new IOException("Spotify HTTP " + r.statusCode() + " " + url);
		}
		return JsonParser.parseString(r.body()).getAsJsonObject();
	}

	private void send(HttpRequest req) throws IOException, InterruptedException {
		int code = sendCode(req);
		if (code >= 400) {
			throw new IOException("Spotify HTTP " + code);
		}
	}

	private int sendCode(HttpRequest req) throws IOException, InterruptedException {
		return HTTP.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private static YandexApi.Track parseTrack(JsonObject track) {
		if (track == null || track.isJsonNull()) {
			return null;
		}
		String id = str(track, "id");
		if (id.isEmpty()) {
			return null;
		}
		String title = str(track, "name");
		StringBuilder artists = new StringBuilder();
		if (track.has("artists") && track.get("artists").isJsonArray()) {
			for (JsonElement e : track.getAsJsonArray("artists")) {
				if (!artists.isEmpty()) {
					artists.append(", ");
				}
				artists.append(str(e.getAsJsonObject(), "name"));
			}
		}
		long duration = track.has("duration_ms") ? track.get("duration_ms").getAsLong() : 0L;
		String cover = "";
		if (track.has("album") && track.get("album").isJsonObject()) {
			JsonObject album = track.getAsJsonObject("album");
			if (album.has("images") && album.get("images").isJsonArray() && !album.getAsJsonArray("images").isEmpty()) {
				cover = str(album.getAsJsonArray("images").get(0).getAsJsonObject(), "url");
			}
		}
		return new YandexApi.Track(id, "spotify:track:" + id, title, artists.toString(), duration, cover);
	}

	private void loadClientId() {
		try {
			if (Files.isRegularFile(CLIENT_FILE)) {
				for (String line : Files.readAllLines(CLIENT_FILE)) {
					String s = line.strip();
					if (!s.isEmpty() && !s.startsWith("#")) {
						clientId = s;
						return;
					}
				}
			} else {
				Files.writeString(CLIENT_FILE, """
					# Вставь Client ID приложения Spotify на строку ниже
					# Dashboard: https://developer.spotify.com/dashboard
					# Redirect URI обязательно: http://127.0.0.1:4389/callback

					""".replace("\n", System.lineSeparator()));
			}
		} catch (IOException e) {
			LOG.warn("spotify client id file", e);
		}
	}

	private void loadTokens() {
		try {
			if (!Files.isRegularFile(TOKEN_FILE)) {
				return;
			}
			String[] parts = Files.readString(TOKEN_FILE).strip().split("\\R", 3);
			if (parts.length >= 2) {
				accessToken = parts[0].strip();
				refreshToken = parts[1].strip();
				accessExpiresAtMs = 0L;
			}
		} catch (IOException ignored) {
		}
	}

	private void saveTokens() throws IOException {
		Files.writeString(TOKEN_FILE, (accessToken == null ? "" : accessToken) + "\n"
			+ (refreshToken == null ? "" : refreshToken) + "\n");
	}

	private static String stripUri(String id) {
		if (id == null) {
			return "";
		}
		int i = id.lastIndexOf(':');
		return i >= 0 ? id.substring(i + 1) : id;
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

	private static String queryParam(String query, String key) {
		if (query == null) {
			return null;
		}
		for (String part : query.split("&")) {
			int eq = part.indexOf('=');
			if (eq > 0 && part.substring(0, eq).equals(key)) {
				return java.net.URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
			}
		}
		return null;
	}

	private static String randomUrlSafe(int bytes) {
		byte[] buf = new byte[bytes];
		new SecureRandom().nextBytes(buf);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
	}

	private static String pkceVerifier() {
		return randomUrlSafe(32);
	}

	private static String pkceChallenge(String verifier) throws Exception {
		byte[] dig = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(dig);
	}
}
