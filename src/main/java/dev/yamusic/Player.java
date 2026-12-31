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
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Player implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private static final Path TOKEN_FILE = FabricLoader.getInstance().getConfigDir().resolve("yamusic-token.txt");
	private static final Path MODE_FILE = TOKEN_FILE.resolveSibling("yamusic-mode.txt");
	private static final Path VOLUME_FILE = TOKEN_FILE.resolveSibling("yamusic-volume.txt");
	private static final Path SHUFFLE_FILE = TOKEN_FILE.resolveSibling("yamusic-shuffle.txt");

	private final YandexApi api;
	private final AudioEngine audio = new AudioEngine();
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
	private Thread worker;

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
		audio.onFinished(() -> actions.offer(Action.NEXT));
	}

	State state() {
		YandexApi.Track track = current();
		CoverArt art = state.art();
		boolean playing = audio.playing();
		long position = scrubMs != null ? scrubMs : (audio.active() ? audio.positionMs() : 0L);
		long duration = track != null ? Math.max(track.durationMs(), audio.durationMs()) : 0L;
		boolean liked = track != null && api.isLiked(track.id());
		float volume = audio.volume();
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
				api.accountName(),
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
			api.accountName(),
			pendingCode,
			statusMessage,
			liked,
			volume
		);
	}

	boolean refused() {
		return false;
	}

	Source mode() {
		return mode;
	}

	boolean loggedIn() {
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
		if (!api.loggedIn()) {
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
		mode = Source.SEARCH;
		waveSession = null;
		queue = tracks;
		index = Math.clamp(pendingSearchIndex, 0, queue.size() - 1);
		statusMessage = "";
		loadIndex(index, gen, true);
	}

	/** Re-fetch queue after a connection / API error. */
	void retry() {
		if (!api.loggedIn()) {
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
		// Official Yandex Music OAuth app has no localhost Callback URL,
		// so browser login uses the device-code flow (opens ya.ru/device).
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
		try {
			Files.writeString(VOLUME_FILE, Float.toString(audio.volume()));
		} catch (IOException ignored) {
		}
	}

	private long durationForSeek() {
		long dur = Math.max(audio.durationMs(), state.duration());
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
		if (!audio.active()) {
			return;
		}
		scrubMs = msFromProgress(progress);
	}

	/** Commit scrub position and restart decode from there. */
	void scrubEnd() {
		Long ms = scrubMs;
		scrubMs = null;
		if (ms == null || !audio.active()) {
			return;
		}
		audio.seek(ms);
	}

	/** Click-to-seek (or set scrub preview + commit in one go). */
	void seek(float progress) {
		if (!audio.active()) {
			return;
		}
		scrubMs = null;
		audio.seek(msFromProgress(progress));
	}

	boolean canSeek() {
		return audio.active() && durationForSeek() > 0L;
	}

	byte[] fetchCover(String coverUrl) throws Exception {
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
		if (api.token() != null) {
			actions.offer(Action.RELOAD);
		} else {
			publish(State.empty(Status.NEED_AUTH));
		}
	}

	private void loop() {
		while (running.get()) {
			try {
				Action action = actions.take();
				switch (action) {
					case RELOAD -> reload();
					case LOGIN_CODE -> beginCodeLogin();
					case LOGOUT -> doLogout();
					case PREVIOUS -> skip(-1);
					case NEXT -> skip(1);
					case TOGGLE -> togglePlay();
					case LIKE -> like(true);
					case DISLIKE -> like(false);
					case PLAY_CURRENT -> {
						if (index >= 0 && index < queue.size() && !audio.active()) {
							loadIndex(index, generation.get(), true);
						}
					}
					case PLAY_SEARCH -> playPendingSearch();
				}
				if (api.loggedIn() && pendingCode != null) {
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
				statusMessage = e.getMessage() == null ? "Ошибка" : e.getMessage();
				publish(State.empty(Status.ERROR).withMessage(statusMessage));
			}
		}
	}

	private void beginCodeLogin() throws Exception {
		api.cancelCodeLogin();
		pendingCode = api.beginDeviceLogin();
		Util.copyText(pendingCode.userCode());
		statusMessage = "Жду подтверждение в браузере…";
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
		api.logout();
		api.cancelCodeLogin();
		queue = List.of();
		index = -1;
		waveSession = null;
		wavePlayed.clear();
		pendingCode = null;
		statusMessage = "";
		LyricOverlay.clear();
		try {
			Files.deleteIfExists(TOKEN_FILE);
		} catch (IOException ignored) {
		}
		publish(State.empty(Status.NEED_AUTH));
	}

	private void reload() throws Exception {
		int gen = generation.incrementAndGet();
		audio.stop();
		publish(State.empty(Status.LOADING).withMessage("Загружаю…"));
		if (api.token() != null && !api.loggedIn()) {
			api.verify();
			saveToken();
		}
		if (!api.loggedIn()) {
			publish(State.empty(Status.NEED_AUTH));
			return;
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
			YandexApi.WaveBatch batch = api.startWave(avoid.isEmpty() ? null : avoid);
			waveSession = batch.sessionId();
			List<YandexApi.Track> raw = new ArrayList<>(batch.tracks());
			if (!avoid.isEmpty() && raw.size() > 1) {
				List<YandexApi.Track> filtered = new ArrayList<>();
				for (YandexApi.Track t : raw) {
					if (!avoid.contains(t.fullId())) {
						filtered.add(t);
					}
				}
				if (!filtered.isEmpty()) {
					raw = filtered;
				}
			}
			Collections.shuffle(raw, ThreadLocalRandom.current());
			tracks = raw;
			statusMessage = "Волна обновлена";
		} else {
			waveSession = null;
			tracks = api.likedTracks();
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
		// Only prepare metadata in menus; audio starts in-world or via play button.
		loadIndex(index, gen, shouldAutoplay());
	}

	/** True when the player is already inside a world (not the title screen). */
	private static boolean shouldAutoplay() {
		Minecraft mc = Minecraft.getInstance();
		return mc != null && mc.player != null && mc.level != null;
	}

	void onEnteredWorld() {
		if (!api.loggedIn() || queue.isEmpty() || audio.active()) {
			return;
		}
		actions.offer(Action.PLAY_CURRENT);
	}

	void onLeftWorld() {
		if (audio.active()) {
			audio.stop();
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
					api.accountName(),
					null,
					"",
					api.isLiked(track.id()),
					audio.volume()
				));
			}
		}
	}

	private void togglePlay() throws Exception {
		if (!api.loggedIn()) {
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
		if (track == null || !api.loggedIn()) {
			return;
		}
		if (love) {
			boolean next = !api.isLiked(track.id());
			api.setLiked(track.id(), next);
			statusMessage = next ? "Добавлено в любимое" : "Убрано из любимого";
		} else {
			api.dislike(track.id());
			statusMessage = "Дизлайк";
			if (mode == Source.LIKED) {
				List<YandexApi.Track> trimmed = new ArrayList<>(queue);
				trimmed.removeIf(t -> t.id().equals(track.id()));
				queue = List.copyOf(trimmed);
				if (queue.isEmpty()) {
					audio.stop();
					index = -1;
					publish(State.empty(Status.EMPTY).withMessage("Нет любимых треков"));
					return;
				}
				int gen = generation.incrementAndGet();
				loadIndex(Math.min(index, queue.size() - 1), gen, shouldAutoplay());
			} else {
				skip(1);
			}
		}
	}

	private void skip(int delta) throws Exception {
		if (queue.isEmpty()) {
			if (api.loggedIn()) {
				reload();
			}
			return;
		}
		int gen = generation.incrementAndGet();
		boolean keepPlaying = shouldAutoplay() || audio.active() || audio.playing();
		if (shuffle && queue.size() > 1 && delta != 0) {
			if (mode == Source.WAVE && wavePlayed.size() >= Math.max(1, queue.size() - 1)) {
				List<YandexApi.Track> more = api.moreWave(waveSession, List.copyOf(wavePlayed)).tracks();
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
			loadIndex(next, gen, keepPlaying);
			return;
		}
		int next = index + delta;
		if (mode == Source.WAVE && next >= queue.size()) {
			List<YandexApi.Track> more = api.moreWave(waveSession, List.copyOf(wavePlayed)).tracks();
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
			if (mode == Source.LIKED || mode == Source.SEARCH) {
				next = 0;
			} else {
				statusMessage = "Треки закончились";
				publish(State.empty(Status.EMPTY).withMessage(statusMessage));
				return;
			}
		}
		loadIndex(next, gen, keepPlaying);
	}

	private void loadIndex(int nextIndex, int gen, boolean startAudio) throws Exception {
		if (nextIndex < 0 || nextIndex >= queue.size() || generation.get() != gen) {
			return;
		}
		YandexApi.Track track = queue.get(nextIndex);
		index = nextIndex;
		statusMessage = "Загрузка…";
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
			api.accountName(),
			null,
			statusMessage,
			api.isLiked(track.id()),
			audio.volume()
		));
		CoverArt art = null;
		try {
			byte[] cover = api.downloadCover(track.coverUrl());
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
		LyricOverlay.request(api, track);
		if (!startAudio) {
			statusMessage = "";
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
				api.accountName(),
				null,
				"",
				api.isLiked(track.id()),
				audio.volume()
			));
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
			api.accountName(),
			null,
			"",
			api.isLiked(track.id()),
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
		audio.close();
		if (worker != null) {
			worker.interrupt();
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
		RELOAD,
		LOGIN_CODE,
		LOGOUT,
		LIKE,
		DISLIKE,
		PLAY_CURRENT,
		PLAY_SEARCH
	}
}
