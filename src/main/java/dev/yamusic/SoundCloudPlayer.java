package dev.yamusic;

import com.sedmelluq.discord.lavaplayer.filter.FloatPcmAudioFilter;
import com.sedmelluq.discord.lavaplayer.filter.PcmFilterFactory;
import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.DefaultAudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.event.AudioEventAdapter;
import com.sedmelluq.discord.lavaplayer.source.local.LocalAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackEndReason;
import com.sedmelluq.discord.lavaplayer.track.playback.MutableAudioFrame;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays SoundCloud audio downloaded by {@link SoundCloudApi} (MP3 or fMP4 AAC)
 * through LavaPlayer's local source into a Java Sound line.
 */
final class SoundCloudPlayer implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");

	private final AudioPlayerManager manager;
	private final AudioPlayer player;
	private final AtomicBoolean playing = new AtomicBoolean();
	private final AtomicBoolean paused = new AtomicBoolean();
	private final AtomicLong positionMs = new AtomicLong();
	private volatile long durationMs;
	private volatile Runnable onFinished;
	private volatile float volume = 0.85f;
	private volatile SourceDataLine line;
	private volatile Thread pump;
	private volatile AudioTrack current;
	private volatile Path tempFile;

	SoundCloudPlayer() {
		manager = new DefaultAudioPlayerManager();
		manager.registerSourceManager(new LocalAudioSourceManager());
		player = manager.createPlayer();
		player.addListener(new AudioEventAdapter() {
			@Override
			public void onTrackEnd(AudioPlayer audioPlayer, AudioTrack track, AudioTrackEndReason endReason) {
				playing.set(false);
				paused.set(false);
				closeLine();
				deleteTemp();
				if (endReason.mayStartNext) {
					Runnable done = onFinished;
					if (done != null) {
						done.run();
					}
				}
			}

			@Override
			public void onTrackException(AudioPlayer audioPlayer, AudioTrack track, FriendlyException exception) {
				LOG.warn("SoundCloud track error: {}", exception.getMessage());
				playing.set(false);
				deleteTemp();
			}
		});
		player.setFilterFactory(pcmFactory());
	}

	void onFinished(Runnable runnable) {
		this.onFinished = runnable;
	}

	void setVolume(float value) {
		volume = Math.clamp(value, 0f, 1f);
		player.setVolume(Math.round(volume * 100f));
	}

	boolean playing() {
		return playing.get() && !paused.get();
	}

	boolean active() {
		return playing.get();
	}

	long positionMs() {
		AudioTrack t = current;
		if (t != null) {
			return t.getPosition();
		}
		return positionMs.get();
	}

	long durationMs() {
		AudioTrack t = current;
		if (t != null && t.getDuration() > 0L && t.getDuration() != Long.MAX_VALUE) {
			return t.getDuration();
		}
		return durationMs;
	}

	/** @deprecated client_id is handled by {@link SoundCloudApi} downloads. */
	void useClientId(String clientId) {
		// no-op — kept for call-site compatibility
	}

	/** Play raw MP3 / fMP4 bytes previously downloaded from SoundCloud. */
	void playBytes(byte[] data, long expectedDurationMs) throws Exception {
		if (data == null || data.length < 64) {
			throw new IOException("Пустой аудиофайл SoundCloud");
		}
		stop(false);
		durationMs = expectedDurationMs;
		positionMs.set(0L);
		paused.set(false);
		boolean mp3 = looksLikeMp3(data);
		Path file = Files.createTempFile("yamusic-sc-", mp3 ? ".mp3" : ".m4a");
		Files.write(file, data);
		tempFile = file;
		CompletableFuture<AudioTrack> loaded = new CompletableFuture<>();
		manager.loadItem(file.toAbsolutePath().toString(), new AudioLoadResultHandler() {
			@Override
			public void trackLoaded(AudioTrack track) {
				loaded.complete(track);
			}

			@Override
			public void playlistLoaded(AudioPlaylist playlist) {
				if (playlist.getTracks().isEmpty()) {
					loaded.completeExceptionally(new IOException("Пустой playlist"));
				} else {
					loaded.complete(playlist.getTracks().get(0));
				}
			}

			@Override
			public void noMatches() {
				loaded.completeExceptionally(new IOException("LavaPlayer не распознал файл SoundCloud"));
			}

			@Override
			public void loadFailed(FriendlyException exception) {
				loaded.completeExceptionally(exception);
			}
		});
		AudioTrack track;
		try {
			track = loaded.get(30, TimeUnit.SECONDS);
		} catch (ExecutionException e) {
			deleteTemp();
			Throwable c = e.getCause() == null ? e : e.getCause();
			throw new IOException(c.getMessage() == null ? "Не удалось открыть аудио SoundCloud" : c.getMessage(), c);
		} catch (Exception e) {
			deleteTemp();
			throw e;
		}
		current = track;
		playing.set(true);
		player.setVolume(Math.round(volume * 100f));
		player.playTrack(track);
		pump = Thread.ofPlatform().daemon().name("YaMusic sc-pump").start(this::pumpFrames);
	}

	/** Legacy permalink loader — unused; prefer {@link #playBytes}. */
	void play(String permalinkOrUrl, long expectedDurationMs) throws Exception {
		throw new IOException("Используй downloadAudio + playBytes");
	}

	private static boolean looksLikeMp3(byte[] data) {
		if (data.length >= 3 && data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
			return true;
		}
		return data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0;
	}

	void seek(long ms) {
		AudioTrack t = current;
		if (t != null) {
			t.setPosition(Math.max(0L, ms));
			positionMs.set(t.getPosition());
		}
	}

	void toggle() {
		if (!playing.get()) {
			return;
		}
		paused.set(!paused.get());
		player.setPaused(paused.get());
	}

	void pause() {
		paused.set(true);
		player.setPaused(true);
	}

	void resume() {
		if (playing.get()) {
			paused.set(false);
			player.setPaused(false);
		}
	}

	void stop() {
		stop(true);
	}

	private void stop(boolean clear) {
		player.stopTrack();
		playing.set(false);
		paused.set(false);
		current = null;
		Thread t = pump;
		if (t != null) {
			t.interrupt();
			try {
				t.join(1000L);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}
		pump = null;
		closeLine();
		deleteTemp();
		if (clear) {
			positionMs.set(0L);
			durationMs = 0L;
		}
	}

	private void deleteTemp() {
		Path f = tempFile;
		tempFile = null;
		if (f != null) {
			try {
				Files.deleteIfExists(f);
			} catch (IOException ignored) {
			}
		}
	}

	private void pumpFrames() {
		ByteBuffer buf = ByteBuffer.allocate(4096);
		MutableAudioFrame frame = new MutableAudioFrame();
		frame.setBuffer(buf);
		while (playing.get() && !Thread.currentThread().isInterrupted()) {
			try {
				if (paused.get()) {
					Thread.sleep(40L);
					continue;
				}
				buf.clear();
				if (!player.provide(frame)) {
					Thread.sleep(10L);
				}
			} catch (InterruptedException e) {
				return;
			} catch (Exception e) {
				LOG.debug("sc pump: {}", e.toString());
			}
		}
	}

	private PcmFilterFactory pcmFactory() {
		return (track, format, output) -> List.of(new FloatPcmAudioFilter() {
			private SourceDataLine localLine;

			@Override
			public void process(float[][] input, int offset, int length) throws InterruptedException {
				ensureLine(format.sampleRate, format.channelCount);
				int channels = format.channelCount;
				byte[] pcm = new byte[length * channels * 2];
				int bi = 0;
				for (int i = 0; i < length; i++) {
					for (int ch = 0; ch < channels; ch++) {
						float s = input[ch][offset + i] * volume;
						int v = Math.round(s * 32767f);
						v = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
						pcm[bi++] = (byte) v;
						pcm[bi++] = (byte) (v >> 8);
					}
				}
				SourceDataLine l = localLine;
				if (l != null) {
					l.write(pcm, 0, pcm.length);
				}
				AudioTrack t = current;
				if (t != null) {
					positionMs.set(t.getPosition());
				}
				output.process(input, offset, length);
			}

			private void ensureLine(int sampleRate, int channels) {
				if (localLine != null) {
					return;
				}
				try {
					AudioFormat af = new AudioFormat(sampleRate, 16, channels, true, false);
					DataLine.Info info = new DataLine.Info(SourceDataLine.class, af);
					SourceDataLine l = (SourceDataLine) AudioSystem.getLine(info);
					l.open(af);
					l.start();
					localLine = l;
					line = l;
				} catch (Exception e) {
					LOG.warn("SoundCloud audio line failed", e);
				}
			}

			@Override
			public void seekPerformed(long requestedTime, long providedTime) {
				output.seekPerformed(requestedTime, providedTime);
			}

			@Override
			public void flush() throws InterruptedException {
				output.flush();
			}

			@Override
			public void close() {
				try {
					output.close();
				} catch (Exception ignored) {
				}
			}
		});
	}

	private void closeLine() {
		SourceDataLine l = line;
		line = null;
		if (l != null) {
			try {
				l.stop();
				l.close();
			} catch (Exception ignored) {
			}
		}
	}

	@Override
	public void close() {
		stop(true);
		manager.shutdown();
	}
}
