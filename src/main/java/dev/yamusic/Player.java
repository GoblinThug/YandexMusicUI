package dev.yamusic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Player implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private static final Path TOKEN_FILE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-token.txt");
	private static final Path MODE_FILE = TOKEN_FILE.resolveSibling("yamusic-mode.txt");
	private static final Path VOLUME_FILE = TOKEN_FILE.resolveSibling("yamusic-volume.txt");
	private static final Path SHUFFLE_FILE = TOKEN_FILE.resolveSibling("yamusic-shuffle.txt");

	private final YandexApi api;
	private final SpotifyApi spotify = new SpotifyApi();
	private final SoundCloudApi soundcloud = new SoundCloudApi();
	private final AudioEngine audio = new AudioEngine();
	private volatile SoundCloudPlayer scPlayer;
	private final ArrayBlockingQueue<Action> actions = new ArrayBlockingQueue<>(8);
	private final AtomicBoolean running = new AtomicBoolean();
	private final AtomicInteger generation = new AtomicInteger();
	private volatile Source mode = Source.LIKED;
	private volatile State state = State.empty(Status.NEED_AUTH);
	private volatile List<YandexApi.Track> queue = List.of();
	private volatile int index = -1;
	private volatile String waveSession;
	private final List<String> wavePlayed = new ArrayList<>();
	/** Recent track ids to exclude when reshuffling «Моя волна». */
	private volatile List<String> waveExclude = List.of();
	private volatile YandexApi.DeviceCode pendingCode;
	private volatile String statusMessage = "";
	/** Non-null while the user is dragging the progress bar (preview only). */
	private volatile Long scrubMs;
	private volatile List<YandexApi.Track> pendingSearchQueue = List.of();
	private volatile int pendingSearchIndex;
	private volatile boolean shuffle;
	private volatile boolean remotePlaying;
	private volatile long remotePosMs;
	private volatile long remotePosSampledAt;
	private volatile String remoteTrackId = "";
	/** Consecutive SoundCloud play failures — capped so UI does not skip forever. */
	private int scFailStreak;
	/** SoundCloud currently playing through {@link AudioEngine} (progressive MP3). */
	private volatile boolean scUsesAudio;
	private Thread worker;
	private Thread spotifyPoller;

	boolean usingSpotify() {
		return LyricSettings.musicService == MusicService.SPOTIFY;
	}

	boolean usingSoundCloud() {
		return LyricSettings.musicService == MusicService.SOUNDCLOUD;
	}

	SpotifyApi spotify() {
		return spotify;
	}

	MusicService service() {
		return LyricSettings.musicService;
	}

	private String activeAccount() {
		if (usingSpotify()) {
			return spotify.accountName();
		}
		if (usingSoundCloud()) {
			return soundcloud.accountName();
		}
		return api.accountName();
	}

	private String authHint() {
		return switch (LyricSettings.musicService) {
			case SPOTIFY -> spotify.hasClientId()
				? "Войди в Spotify"
				: "Укажи Client ID в config/yamusic-spotify-client.txt";
			case SOUNDCLOUD -> "Нажми «Войти через SoundCloud»";
			case YANDEX -> "Войди в Яндекс Музыку";
		};
	}

	synchronized void switchService(MusicService next) {
		if (next == null) {
			next = MusicService.YANDEX;
		}
		MusicService prev = LyricSettings.musicService;
		if (prev == next) {
			if (!loggedIn()) {
				publish(State.empty(Status.NEED_AUTH).withMessage(authHint()));
			}
			return;
		}
		if (prev == MusicService.SOUNDCLOUD) {
			soundcloud.logout();
		}
		LyricSettings.musicService = next;
		LyricSettings.save();
		audio.stop();
		stopSc();
		remotePlaying = false;
		queue = List.of();
		index = -1;
		waveSession = null;
		wavePlayed.clear();
		pendingCode = null;
		generation.incrementAndGet();
		actions.clear();
		statusMessage = switch (next) {
			case SPOTIFY -> "Spotify: звук из приложения Spotify (Premium)";
			case SOUNDCLOUD -> "SoundCloud: воспроизведение в моде";
			case YANDEX -> "";
		};
		if (loggedIn()) {
			actions.offer(Action.RELOAD);
		} else {
			publish(State.empty(Status.NEED_AUTH).withMessage(authHint()));
		}
	}

	Player() {
		String saved = null;
		try {
			if (Files.isRegularFile(TOKEN_FILE)) {
				saved = Files.readString(TOKEN_FILE).strip();
			}
		} catch (IOException ignored) {
		}
		api = new YandexApi(saved);
		try {
			if (Files.isRegularFile(MODE_FILE)) {
				Source savedMode = Source.valueOf(Files.readString(MODE_FILE).strip());
				mode = savedMode == Source.SEARCH ? Source.LIKED : savedMode;
			}
		} catch (Exception ignored) {
		}
		try {
			if (Files.isRegularFile(VOLUME_FILE)) {
				audio.setVolume(Float.parseFloat(Files.readString(VOLUME_FILE).strip()));
			}
		} catch (Exception ignored) {
		}
		try {
			if (Files.isRegularFile(SHUFFLE_FILE)) {
				shuffle = Boolean.parseBoolean(Files.readString(SHUFFLE_FILE).strip());
			}
		} catch (Exception ignored) {
		}
		audio.onFinished(() -> actions.offer(Action.AUTO_NEXT));
	}

	private SoundCloudPlayer sc() {
		SoundCloudPlayer p = scPlayer;
		if (p == null) {
			synchronized (this) {
				p = scPlayer;
				if (p == null) {
					p = new SoundCloudPlayer();
					p.onFinished(() -> actions.offer(Action.AUTO_NEXT));
					p.setVolume(audio.volume());
					scPlayer = p;
				}
			}
		}
		return p;
	}

	private void stopSc() {
		scUsesAudio = false;
		SoundCloudPlayer p = scPlayer;
		if (p != null) {
			p.stop();
		}
	}

	private boolean scActive() {
		if (scUsesAudio) {
			return audio.active();
		}
		SoundCloudPlayer p = scPlayer;
		return p != null && p.active();
	}

	private boolean scPlaying() {
		if (scUsesAudio) {
			return audio.playing();
		}
		SoundCloudPlayer p = scPlayer;
		return p != null && p.playing();
	}

	State state() {
		YandexApi.Track track = current();
		CoverArt art = state.art();
		boolean playing;
		long position;
		long duration;
		if (usingSpotify()) {
			playing = remotePlaying;
			if (scrubMs != null) {
				position = scrubMs;
			} else if (remotePlaying) {
				position = remotePosMs + Math.max(0L, System.currentTimeMillis() - remotePosSampledAt);
			} else {
				position = remotePosMs;
			}
			duration = track != null ? track.durationMs() : state.duration();
			if (duration > 0L) {
				position = Math.clamp(position, 0L, duration);
			}
		} else if (usingSoundCloud()) {
			if (scUsesAudio) {
				playing = audio.playing();
				position = scrubMs != null ? scrubMs : (audio.active() ? audio.positionMs() : 0L);
				duration = track != null ? Math.max(track.durationMs(), audio.durationMs()) : 0L;
			} else {
				SoundCloudPlayer scp = scPlayer;
				playing = scp != null && scp.playing();
				position = scrubMs != null ? scrubMs : (scp != null && scp.active() ? scp.positionMs() : 0L);
				duration = track != null
					? Math.max(track.durationMs(), scp != null ? scp.durationMs() : 0L)
					: 0L;
			}
		} else {
			playing = audio.playing();
			position = scrubMs != null ? scrubMs : (audio.active() ? audio.positionMs() : 0L);
			duration = track != null ? Math.max(track.durationMs(), audio.durationMs()) : 0L;
		}
		boolean liked = track != null && isLiked(track.id());
		float volume = audio.volume();
		String account = activeAccount();
		if (state.status() == Status.READY && track != null) {
			return new State(
				Status.READY,
				mode,
				track.title(),
				track.artist(),
				playing,
				position,
				duration,
				System.nanoTime(),
				art,
				account,
				pendingCode,
				statusMessage,
				liked,
				volume
			);
		}
		return new State(
			state.status(),
			mode,
			state.title(),
			state.artist(),
			false,
			0L,
			0L,
			System.nanoTime(),
			state.art(),
			account,
			pendingCode,
			statusMessage,
			liked,
			volume
		);
	}

	private boolean isLiked(String trackId) {
		if (usingSpotify()) {
			return spotify.isLiked(trackId);
		}
		if (usingSoundCloud()) {
			return soundcloud.isLiked(trackId);
		}
		return api.isLiked(trackId);
	}

	boolean refused() {
		return false;
	}

	Source mode() {
		return mode;
	}

	boolean loggedIn() {
		if (usingSpotify()) {
			return spotify.loggedIn();
		}
		if (usingSoundCloud()) {
			return soundcloud.loggedIn();
		}
		return api.loggedIn();
	}

	YandexApi.DeviceCode pendingCode() {
		return pendingCode;
	}

	synchronized void select(Source source) {
		if (source == Source.SEARCH) {
			return;
		}
		boolean same = mode == source;
		mode = source;
		try {
			Files.writeString(MODE_FILE, source.name());
		} catch (IOException ignored) {
		}
		if (!loggedIn()) {
			return;
		}
		// Re-click «Моя волна» always starts a fresh shuffled wave session.
		if (source == Source.WAVE) {
			LinkedHashSet<String> avoid = new LinkedHashSet<>(wavePlayed);
			YandexApi.Track cur = current();
			if (cur != null) {
				avoid.add(cur.fullId());
			}
			for (YandexApi.Track t : queue) {
				if (avoid.size() >= 40) {
					break;
				}
				avoid.add(t.fullId());
			}
			waveExclude = List.copyOf(avoid);
			waveSession = null;
			statusMessage = "Перемешиваю волну…";
			actions.offer(Action.RELOAD);
			return;
		}
		if (!same) {
			actions.offer(Action.RELOAD);
		}
	}

	boolean shuffle() {
		return shuffle;
	}

	void toggleShuffle() {
		shuffle = !shuffle;
		try {
			Files.writeString(SHUFFLE_FILE, Boolean.toString(shuffle));
		} catch (IOException ignored) {
		}
		statusMessage = shuffle ? "Случайный порядок" : "По порядку";
	}

	/** Blocking API search — call off the render thread. */
	List<YandexApi.Track> searchTracks(String query) throws Exception {
		if (usingSpotify()) {
			if (!spotify.loggedIn()) {
				throw new IOException("Нужен вход в Spotify");
			}
			return spotify.searchTracks(query, 20);
		}
		if (usingSoundCloud()) {
			if (!soundcloud.loggedIn()) {
				throw new IOException("Нужен вход в SoundCloud");
			}
			return soundcloud.searchTracks(query, 20);
		}
		if (!api.loggedIn()) {
			if (api.token() != null) {
				api.verify();
				saveToken();
			}
		}
		if (!api.loggedIn()) {
			throw new IOException("Нужен вход");
		}
		return api.searchTracks(query, 20);
	}

	/** Replace the queue with search hits and start playing one of them. */
	void playSearchResults(List<YandexApi.Track> tracks, int startIndex) {
		if (tracks == null || tracks.isEmpty()) {
			return;
		}
		pendingSearchQueue = List.copyOf(tracks);
		pendingSearchIndex = Math.clamp(startIndex, 0, tracks.size() - 1);
		actions.offer(Action.PLAY_SEARCH);
	}

	private void playPendingSearch() throws Exception {
		List<YandexApi.Track> tracks = pendingSearchQueue;
		if (tracks.isEmpty()) {
			return;
		}
		int gen = generation.incrementAndGet();
		audio.stop();
		stopSc();
		mode = Source.SEARCH;
		waveSession = null;
		queue = tracks;
		index = Math.clamp(pendingSearchIndex, 0, queue.size() - 1);
		statusMessage = "";
		loadIndex(index, gen, true);
	}

	/** Re-fetch queue after a connection / API error. */
	void retry() {
		if (!loggedIn()) {
			actions.offer(Action.LOGIN_CODE);
			return;
		}
		statusMessage = "Перезапуск…";
		publish(State.empty(Status.LOADING).withMessage(statusMessage));
		actions.offer(Action.RELOAD);
	}

	synchronized void send(Action action) {
		actions.offer(action);
	}

	void startBrowserLogin() {
		actions.offer(Action.LOGIN_CODE);
	}

	void logout() {
		actions.offer(Action.LOGOUT);
	}

	float volume() {
		return audio.volume();
	}

	void setVolume(float value) {
		audio.setVolume(value);
		SoundCloudPlayer scp = scPlayer;
		if (scp != null) {
			scp.setVolume(value);
		}
		try {
			Files.writeString(VOLUME_FILE, Float.toString(audio.volume()));
		} catch (IOException ignored) {
		}
		if (usingSpotify() && spotify.loggedIn()) {
			try {
				spotify.setVolumePercent(Math.round(audio.volume() * 100f));
			} catch (Exception ignored) {
			}
		}
	}

	private long durationForSeek() {
		long dur = state.duration();
		if (usingSoundCloud()) {
			if (scUsesAudio) {
				dur = Math.max(audio.durationMs(), dur);
			} else {
				SoundCloudPlayer scp = scPlayer;
				if (scp != null) {
					dur = Math.max(scp.durationMs(), dur);
				}
			}
		} else if (!usingSpotify()) {
			dur = Math.max(audio.durationMs(), dur);
		}
		YandexApi.Track track = current();
		if (track != null) {
			dur = Math.max(dur, track.durationMs());
		}
		return dur;
	}

	private long msFromProgress(float progress) {
		long dur = durationForSeek();
		if (dur <= 0L) {
			return 0L;
		}
		return Math.round(Math.clamp(progress, 0f, 1f) * Math.max(0L, dur - 1L));
	}

	/** Live preview while dragging the progress bar (no decode restart yet). */
	void scrub(float progress) {
		if (!canSeek()) {
			return;
		}
		scrubMs = msFromProgress(progress);
	}

	/** Commit scrub position and restart decode from there. */
	void scrubEnd() {
		Long ms = scrubMs;
		scrubMs = null;
		if (ms == null || !canSeek()) {
			return;
		}
		if (usingSpotify()) {
			try {
				spotify.seek(ms);
				remotePosMs = ms;
				remotePosSampledAt = System.currentTimeMillis();
			} catch (Exception e) {
				statusMessage = e.getMessage() == null ? "Seek ошибка" : e.getMessage();
			}
			return;
		}
		if (usingSoundCloud()) {
			if (scUsesAudio) {
				audio.seek(ms);
			} else {
				sc().seek(ms);
			}
			return;
		}
		audio.seek(ms);
	}

	/** Click-to-seek (or set scrub preview + commit in one go). */
	void seek(float progress) {
		if (!canSeek()) {
			return;
		}
		scrubMs = null;
		long ms = msFromProgress(progress);
		if (usingSpotify()) {
			try {
				spotify.seek(ms);
				remotePosMs = ms;
				remotePosSampledAt = System.currentTimeMillis();
			} catch (Exception e) {
				statusMessage = e.getMessage() == null ? "Seek ошибка" : e.getMessage();
			}
			return;
		}
		if (usingSoundCloud()) {
			if (scUsesAudio) {
				audio.seek(ms);
			} else {
				sc().seek(ms);
			}
			return;
		}
		audio.seek(ms);
	}

	boolean canSeek() {
		if (usingSpotify()) {
			return state.status() == Status.READY && durationForSeek() > 0L;
		}
		if (usingSoundCloud()) {
			return scActive() && durationForSeek() > 0L;
		}
		return audio.active() && durationForSeek() > 0L;
	}

	byte[] fetchCover(String coverUrl) throws Exception {
		if (usingSpotify()) {
			return spotify.downloadCover(coverUrl);
		}
		if (usingSoundCloud()) {
			return soundcloud.downloadCover(coverUrl);
		}
		return api.downloadCover(coverUrl);
	}

	void likeCurrent() {
		actions.offer(Action.LIKE);
	}

	void dislikeCurrent() {
		actions.offer(Action.DISLIKE);
	}

	void start() {
		if (!running.compareAndSet(false, true)) {
			return;
		}
		worker = Thread.ofPlatform().daemon().name("YaMusic player").start(this::loop);
		ensureSpotifyPoller();
		if (usingSpotify()) {
			if (spotify.loggedIn()) {
				actions.offer(Action.RELOAD);
			} else {
				publish(State.empty(Status.NEED_AUTH).withMessage(authHint()));
			}
		} else if (usingSoundCloud()) {
			if (soundcloud.loggedIn()) {
				actions.offer(Action.RELOAD);
			} else {
				publish(State.empty(Status.NEED_AUTH).withMessage(authHint()));
			}
		} else if (api.token() != null) {
			actions.offer(Action.RELOAD);
		} else {
			publish(State.empty(Status.NEED_AUTH));
		}
	}

	private void ensureSpotifyPoller() {
		if (spotifyPoller != null && spotifyPoller.isAlive()) {
			return;
		}
		spotifyPoller = Thread.ofPlatform().daemon().name("YaMusic spotify poll").start(() -> {
			while (running.get()) {
				try {
					Thread.sleep(900L);
					if (!usingSpotify() || !spotify.loggedIn() || state.status() != Status.READY) {
						continue;
					}
					SpotifyApi.Playback pb = spotify.currentlyPlaying();
					remotePlaying = pb.playing();
					remotePosMs = pb.positionMs();
					remotePosSampledAt = System.currentTimeMillis();
					YandexApi.Track cur = current();
					if (cur != null && !pb.trackId().isEmpty() && !pb.trackId().equals(cur.id())
						&& remoteTrackId.equals(cur.id())) {
						// Spotify moved on — follow with next in our queue.
						actions.offer(Action.AUTO_NEXT);
					}
					if (cur != null && pb.durationMs() > 0L && pb.positionMs() >= pb.durationMs() - 600L && !pb.playing()) {
						actions.offer(Action.AUTO_NEXT);
					}
				} catch (InterruptedException e) {
					return;
				} catch (Exception ignored) {
				}
			}
		});
	}

	private void loop() {
		while (running.get()) {
			try {
				Action action = actions.take();
				switch (action) {
					case RELOAD -> reload();
					case LOGIN_CODE -> beginCodeLogin();
					case LOGOUT -> doLogout();
					case PREVIOUS -> skip(-1, keepPlaybackGoing());
					case NEXT -> skip(1, keepPlaybackGoing());
					// Track ended (or Spotify advanced) — audio is already idle, still continue.
					case AUTO_NEXT -> skip(1, true);
					case TOGGLE -> togglePlay();
					case LIKE -> like(true);
					case DISLIKE -> like(false);
					case PLAY_CURRENT -> {
						boolean idle = usingSpotify()
							? !remotePlaying
							: usingSoundCloud() ? !scActive() : !audio.active();
						if (index >= 0 && index < queue.size() && idle) {
							loadIndex(index, generation.get(), true);
						}
					}
					case PLAY_SEARCH -> playPendingSearch();
				}
				if (!usingSpotify() && api.loggedIn() && pendingCode != null) {
					pendingCode = null;
					statusMessage = "";
					if (queue.isEmpty()) {
						reload();
					}
				}
			} catch (InterruptedException e) {
				return;
			} catch (Exception e) {
				LOG.warn("Player loop error", e);
				statusMessage = shortError(e);
				publish(State.empty(Status.ERROR).withMessage(statusMessage));
			}
		}
	}

	private void beginCodeLogin() throws Exception {
		if (usingSpotify()) {
			pendingCode = null;
			if (!spotify.hasClientId()) {
				statusMessage = "Сначала впиши Client ID в config/yamusic-spotify-client.txt";
				publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
				Util.openUrl("https://developer.spotify.com/dashboard");
				return;
			}
			statusMessage = "Открой браузер и подтверди Spotify…";
			publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
			boolean ok = spotify.beginBrowserLogin();
			if (ok) {
				statusMessage = "Spotify подключён";
				actions.offer(Action.RELOAD);
			} else {
				statusMessage = "Вход Spotify отменён";
				publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
			}
			return;
		}
		if (usingSoundCloud()) {
			pendingCode = null;
			statusMessage = "Подключаю SoundCloud…";
			publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
			boolean ok = soundcloud.beginBrowserLogin();
			if (ok) {
				statusMessage = "SoundCloud готов";
				actions.offer(Action.RELOAD);
			} else {
				statusMessage = "Не удалось подключить SoundCloud";
				publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
			}
			return;
		}
		api.cancelCodeLogin();
		pendingCode = api.beginDeviceLogin();
		String code = pendingCode.userCode();
		Util.copyText(code);
		statusMessage = "Код " + code + " скопирован — вставь в браузере";
		publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
		Util.openUrl(deviceLoginUrl(pendingCode));
		Thread.ofVirtual().name("YaMusic wait login").start(() -> {
			for (int i = 0; i < 180 && running.get(); i++) {
				try {
					Thread.sleep(1000L);
				} catch (InterruptedException e) {
					return;
				}
				if (api.loggedIn()) {
					try {
						saveToken();
					} catch (IOException ignored) {
					}
					pendingCode = null;
					statusMessage = "";
					actions.offer(Action.RELOAD);
					return;
				}
			}
			if (!api.loggedIn()) {
				statusMessage = "Время кода истекло — нажми вход ещё раз";
				pendingCode = null;
				publish(State.empty(Status.NEED_AUTH).withMessage(statusMessage));
			}
		});
	}

	private static String deviceLoginUrl(YandexApi.DeviceCode code) {
		String base = code.url() == null || code.url().isBlank() ? "https://ya.ru/device" : code.url();
		String sep = base.contains("?") ? "&" : "?";
		return base + sep + "user_code=" + java.net.URLEncoder.encode(code.userCode(), java.nio.charset.StandardCharsets.UTF_8);
	}

	private void doLogout() {
		generation.incrementAndGet();
		audio.stop();
		stopSc();
		remotePlaying = false;
		if (usingSpotify()) {
			spotify.logout();
		} else if (usingSoundCloud()) {
			soundcloud.logout();
		} else {
			api.logout();
			api.cancelCodeLogin();
			try {
				Files.deleteIfExists(TOKEN_FILE);
			} catch (IOException ignored) {
			}
		}
		queue = List.of();
		index = -1;
		waveSession = null;
		wavePlayed.clear();
		pendingCode = null;
		statusMessage = "";
		LyricOverlay.clear();
		publish(State.empty(Status.NEED_AUTH));
	}

	private void reload() throws Exception {
		int gen = generation.incrementAndGet();
		audio.stop();
		stopSc();
		remotePlaying = false;
		publish(State.empty(Status.LOADING).withMessage("Загружаю…"));
		if (usingSpotify()) {
			if (!spotify.loggedIn()) {
				try {
					spotify.verify();
				} catch (Exception ignored) {
				}
			}
			if (!spotify.loggedIn()) {
				publish(State.empty(Status.NEED_AUTH).withMessage(authHint()));
				return;
			}
			spotify.verify();
		} else if (usingSoundCloud()) {
			if (!soundcloud.loggedIn()) {
				try {
					soundcloud.verify();
				} catch (Exception ignored) {
				}
			}
			if (!soundcloud.loggedIn()) {
				publish(State.empty(Status.NEED_AUTH).withMessage(authHint()));
				return;
			}
			soundcloud.verify();
		} else {
			if (api.token() != null && !api.loggedIn()) {
				api.verify();
				saveToken();
			}
			if (!api.loggedIn()) {
				publish(State.empty(Status.NEED_AUTH));
				return;
			}
		}
		pendingCode = null;
		List<YandexApi.Track> tracks;
		if (mode == Source.SEARCH) {
			mode = Source.LIKED;
		}
		if (mode == Source.WAVE) {
			List<String> avoid = waveExclude;
			waveExclude = List.of();
			wavePlayed.clear();
			YandexApi.WaveBatch batch = usingSpotify()
				? spotify.startWave(avoid.isEmpty() ? null : avoid)
				: usingSoundCloud()
					? soundcloud.startWave(avoid.isEmpty() ? null : avoid)
					: api.startWave(avoid.isEmpty() ? null : avoid);
			waveSession = batch.sessionId();
			List<YandexApi.Track> raw = new ArrayList<>(batch.tracks());
			if (!avoid.isEmpty() && raw.size() > 1) {
				List<YandexApi.Track> filtered = new ArrayList<>();
				for (YandexApi.Track t : raw) {
					if (!avoid.contains(t.fullId()) && !avoid.contains(t.id())) {
						filtered.add(t);
					}
				}
				if (!filtered.isEmpty()) {
					raw = filtered;
				}
			}
			Collections.shuffle(raw, ThreadLocalRandom.current());
			tracks = raw;
			statusMessage = usingSpotify()
				? "Радио Spotify обновлено"
				: usingSoundCloud() ? "Радио SoundCloud обновлено" : "Волна обновлена";
		} else {
			waveSession = null;
			tracks = usingSpotify()
				? spotify.likedTracks()
				: usingSoundCloud() ? soundcloud.likedTracks() : api.likedTracks();
		}
		if (generation.get() != gen) {
			return;
		}
		queue = List.copyOf(tracks);
		index = queue.isEmpty() ? -1 : 0;
		if (queue.isEmpty()) {
			statusMessage = mode == Source.WAVE ? "Волна пуста" : "Нет любимых треков";
			publish(State.empty(Status.EMPTY).withMessage(statusMessage));
			return;
		}
		// After login / reload always land on pause — user presses play.
		loadIndex(index, gen, false);
	}

	/** Whether to keep audio running across skip/dislike (never auto-start on login). */
	private boolean keepPlaybackGoing() {
		return remotePlaying || audio.active() || audio.playing() || scActive() || scPlaying();
	}

	void onEnteredWorld() {
		// Re-entering a world must not resume — leave the track paused.
	}

	void onLeftWorld() {
		boolean was = audio.active() || scActive();
		if (audio.active()) {
			audio.stop();
		}
		if (scActive()) {
			stopSc();
		}
		if (was) {
			YandexApi.Track track = current();
			if (track != null && state.status() == Status.READY) {
				publish(new State(
					Status.READY,
					mode,
					track.title(),
					track.artist(),
					false,
					0L,
					track.durationMs(),
					System.nanoTime(),
					state.art(),
					activeAccount(),
					null,
					"",
					isLiked(track.id()),
					audio.volume()
				));
			}
		}
	}

	private void togglePlay() throws Exception {
		if (!loggedIn()) {
			return;
		}
		if (usingSpotify()) {
			if (remotePlaying) {
				spotify.pause();
				remotePlaying = false;
				return;
			}
			if (index >= 0 && index < queue.size() && remoteTrackId.equals(queue.get(index).id())
				&& remotePosMs > 0L) {
				spotify.resume();
				remotePlaying = true;
				remotePosSampledAt = System.currentTimeMillis();
				return;
			}
			if (index >= 0 && index < queue.size()) {
				loadIndex(index, generation.get(), true);
			} else {
				actions.offer(Action.RELOAD);
			}
			return;
		}
		if (usingSoundCloud()) {
			if (!scActive()) {
				if (index >= 0 && index < queue.size()) {
					loadIndex(index, generation.get(), true);
				} else {
					actions.offer(Action.RELOAD);
				}
				return;
			}
			if (scUsesAudio) {
				audio.toggle();
			} else {
				sc().toggle();
			}
			return;
		}
		if (!audio.active()) {
			if (index >= 0 && index < queue.size()) {
				loadIndex(index, generation.get(), true);
			} else {
				actions.offer(Action.RELOAD);
			}
			return;
		}
		audio.toggle();
	}

	private void like(boolean love) throws Exception {
		YandexApi.Track track = current();
		if (track == null || !loggedIn()) {
			return;
		}
		if (love) {
			boolean next = !isLiked(track.id());
			if (usingSpotify()) {
				spotify.setLiked(track.id(), next);
			} else if (usingSoundCloud()) {
				soundcloud.setLiked(track.id(), next);
			} else {
				api.setLiked(track.id(), next);
			}
			statusMessage = next ? "Добавлено в любимое" : "Убрано из любимого";
		} else {
			if (usingSpotify()) {
				spotify.dislike(track.id());
			} else if (usingSoundCloud()) {
				soundcloud.dislike(track.id());
			} else {
				api.dislike(track.id());
			}
			statusMessage = "Дизлайк";
			if (mode == Source.LIKED) {
				List<YandexApi.Track> trimmed = new ArrayList<>(queue);
				trimmed.removeIf(t -> t.id().equals(track.id()));
				queue = List.copyOf(trimmed);
				if (queue.isEmpty()) {
					audio.stop();
					stopSc();
					remotePlaying = false;
					index = -1;
					publish(State.empty(Status.EMPTY).withMessage("Нет любимых треков"));
					return;
				}
				int gen = generation.incrementAndGet();
				loadIndex(Math.min(index, queue.size() - 1), gen, keepPlaybackGoing());
			} else {
				skip(1, keepPlaybackGoing());
			}
		}
	}

	private void skip(int delta, boolean startAudio) throws Exception {
		if (queue.isEmpty()) {
			if (loggedIn()) {
				reload();
			}
			return;
		}
		int gen = generation.incrementAndGet();
		if (shuffle && queue.size() > 1 && delta != 0) {
			if (mode == Source.WAVE && wavePlayed.size() >= Math.max(1, queue.size() - 1)) {
				List<YandexApi.Track> more = moreWaveTracks();
				if (!more.isEmpty()) {
					List<YandexApi.Track> extended = new ArrayList<>(queue);
					extended.addAll(more);
					queue = List.copyOf(extended);
				}
			}
			int next = index;
			int guard = 0;
			while (next == index && guard++ < 24) {
				next = ThreadLocalRandom.current().nextInt(queue.size());
			}
			if (next == index) {
				next = (index + 1) % queue.size();
			}
			loadIndex(next, gen, startAudio);
			return;
		}
		int next = index + delta;
		if (mode == Source.WAVE && next >= queue.size()) {
			List<YandexApi.Track> more = moreWaveTracks();
			if (!more.isEmpty()) {
				List<YandexApi.Track> extended = new ArrayList<>(queue);
				extended.addAll(more);
				queue = List.copyOf(extended);
			}
		}
		if (next < 0) {
			next = 0;
		}
		if (next >= queue.size()) {
			// Liked / search loop; wave keeps going over known tracks if API has nothing more.
			if (mode == Source.LIKED || mode == Source.SEARCH || (startAudio && !queue.isEmpty())) {
				next = 0;
			} else {
				statusMessage = "Треки закончились";
				publish(State.empty(Status.EMPTY).withMessage(statusMessage));
				return;
			}
		}
		loadIndex(next, gen, startAudio);
	}

	private static String shortError(Throwable e) {
		Throwable c = e;
		while (c.getCause() != null && c.getCause() != c) {
			c = c.getCause();
		}
		String msg = c.getMessage();
		if (msg == null || msg.isBlank()) {
			msg = e.getMessage();
		}
		if (msg == null || msg.isBlank()) {
			return "Ошибка";
		}
		if (msg.contains("FriendlyException") || msg.startsWith("com.")) {
			int colon = msg.lastIndexOf(':');
			if (colon > 0 && colon + 1 < msg.length()) {
				msg = msg.substring(colon + 1).strip();
			}
		}
		if (msg.length() > 72) {
			msg = msg.substring(0, 69) + "…";
		}
		return msg;
	}

	private List<YandexApi.Track> moreWaveTracks() throws Exception {
		List<String> played = List.copyOf(wavePlayed);
		if (usingSpotify()) {
			return spotify.moreWave(waveSession, played).tracks();
		}
		if (usingSoundCloud()) {
			return soundcloud.moreWave(waveSession, played).tracks();
		}
		return api.moreWave(waveSession, played).tracks();
	}

	private void loadIndex(int nextIndex, int gen, boolean startAudio) throws Exception {
		if (nextIndex < 0 || nextIndex >= queue.size() || generation.get() != gen) {
			return;
		}
		YandexApi.Track track = queue.get(nextIndex);
		index = nextIndex;
		statusMessage = "Загрузка…";
		String account = activeAccount();
		publish(new State(
			Status.LOADING,
			mode,
			track.title(),
			track.artist(),
			false,
			0L,
			track.durationMs(),
			System.nanoTime(),
			null,
			account,
			null,
			statusMessage,
			isLiked(track.id()),
			audio.volume()
		));
		CoverArt art = null;
		try {
			byte[] cover = fetchCover(track.coverUrl());
			if (cover != null) {
				art = CoverArt.decode(cover);
			}
		} catch (Exception ignored) {
		}
		if (generation.get() != gen) {
			return;
		}
		if (mode == Source.WAVE && startAudio) {
			wavePlayed.add(track.fullId());
		}
		LyricOverlay.request(usingSpotify() || usingSoundCloud() ? null : api, track);
		if (!startAudio) {
			statusMessage = "";
			remotePlaying = false;
			remoteTrackId = track.id();
			remotePosMs = 0L;
			publish(new State(
				Status.READY,
				mode,
				track.title(),
				track.artist(),
				false,
				0L,
				track.durationMs(),
				System.nanoTime(),
				art,
				account,
				null,
				usingSpotify() ? "Spotify Connect" : "",
				isLiked(track.id()),
				audio.volume()
			));
			return;
		}
		if (usingSpotify()) {
			audio.stop();
			stopSc();
			spotify.playTrack(track.id());
			remotePlaying = true;
			remoteTrackId = track.id();
			remotePosMs = 0L;
			remotePosSampledAt = System.currentTimeMillis();
			statusMessage = "";
			publish(new State(
				Status.READY,
				mode,
				track.title(),
				track.artist(),
				true,
				0L,
				track.durationMs(),
				System.nanoTime(),
				art,
				account,
				null,
				"",
				isLiked(track.id()),
				audio.volume()
			));
			return;
		}
		if (usingSoundCloud()) {
			stopSc();
			audio.stop();
			scUsesAudio = false;
			if (generation.get() != gen) {
				return;
			}
			try {
				byte[] data = soundcloud.downloadAudio(track.id());
				if (generation.get() != gen) {
					return;
				}
				if (data == null || data.length < 64) {
					throw new IOException("SoundCloud: пустой аудиофайл");
				}
				boolean mp3 = (data.length >= 3 && data[0] == 'I' && data[1] == 'D' && data[2] == '3')
					|| (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0);
				if (mp3) {
					scUsesAudio = true;
					audio.play(data, track.durationMs());
				} else {
					sc().playBytes(data, track.durationMs());
				}
				scFailStreak = 0;
				statusMessage = "";
				publish(new State(
					Status.READY,
					mode,
					track.title(),
					track.artist(),
					true,
					0L,
					track.durationMs(),
					System.nanoTime(),
					art,
					account,
					null,
					"",
					isLiked(track.id()),
					audio.volume()
				));
			} catch (Exception e) {
				LOG.warn("SoundCloud play failed for {}: {}", track.id(), e.toString());
				statusMessage = shortError(e);
				scFailStreak++;
				scUsesAudio = false;
				// At most one auto-skip — never spin the queue.
				if (scFailStreak <= 1 && queue.size() > 1 && generation.get() == gen) {
					int next = (nextIndex + 1) % queue.size();
					if (next != nextIndex) {
						loadIndex(next, gen, true);
						return;
					}
				}
				scFailStreak = 0;
				publish(new State(
					Status.READY,
					mode,
					track.title(),
					track.artist(),
					false,
					0L,
					track.durationMs(),
					System.nanoTime(),
					art,
					account,
					null,
					statusMessage,
					isLiked(track.id()),
					audio.volume()
				));
			}
			return;
		}
		byte[] mp3 = api.downloadTrack(track.id());
		if (generation.get() != gen) {
			return;
		}
		statusMessage = "";
		publish(new State(
			Status.READY,
			mode,
			track.title(),
			track.artist(),
			true,
			0L,
			track.durationMs(),
			System.nanoTime(),
			art,
			account,
			null,
			"",
			isLiked(track.id()),
			audio.volume()
		));
		audio.play(mp3, track.durationMs());
	}

	private YandexApi.Track current() {
		if (index < 0 || index >= queue.size()) {
			return null;
		}
		return queue.get(index);
	}

	private void publish(State next) {
		state = next;
	}

	private void saveToken() throws IOException {
		if (api.token() != null) {
			Files.writeString(TOKEN_FILE, api.token());
		}
	}

	@Override
	public void close() {
		running.set(false);
		generation.incrementAndGet();
		api.cancelCodeLogin();
		spotify.cancelLogin();
		soundcloud.cancelLogin();
		audio.close();
		SoundCloudPlayer scp = scPlayer;
		if (scp != null) {
			scp.close();
		}
		if (worker != null) {
			worker.interrupt();
		}
		if (spotifyPoller != null) {
			spotifyPoller.interrupt();
		}
	}

	enum Source {
		LIKED("Любимое"),
		WAVE("Моя волна"),
		SEARCH("Поиск");

		final String label;

		Source(String label) {
			this.label = label;
		}
	}

	enum Status {
		NEED_AUTH,
		LOADING,
		READY,
		EMPTY,
		ERROR
	}

	record State(
		Status status,
		Source source,
		String title,
		String artist,
		boolean playing,
		long position,
		long duration,
		long sampledAt,
		CoverArt art,
		String account,
		YandexApi.DeviceCode deviceCode,
		String message,
		boolean liked,
		float volume
	) {
		static State empty(Status status) {
			return new State(status, Source.LIKED, "", "", false, 0L, 0L, System.nanoTime(), null, "", null, "", false, 0.85f);
		}

		State withMessage(String message) {
			return new State(status, source, title, artist, playing, position, duration, sampledAt, art, account, deviceCode, message, liked, volume);
		}

		boolean ready() {
			return status == Status.READY;
		}

		long elapsed() {
			if (!ready()) {
				return position;
			}
			return Math.clamp(position, 0L, Math.max(duration, position));
		}
	}

	enum Action {
		PREVIOUS,
		TOGGLE,
		NEXT,
		/** Natural end of track — always start the following song. */
		AUTO_NEXT,
		RELOAD,
		LOGIN_CODE,
		LOGOUT,
		LIKE,
		DISLIKE,
		PLAY_CURRENT,
		PLAY_SEARCH
	}
}
