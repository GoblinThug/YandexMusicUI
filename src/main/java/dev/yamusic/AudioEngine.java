package dev.yamusic;

import java.io.ByteArrayInputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class AudioEngine implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private final AtomicBoolean playing = new AtomicBoolean();
	private final AtomicBoolean paused = new AtomicBoolean();
	private final AtomicBoolean stop = new AtomicBoolean();
	private final AtomicLong positionMs = new AtomicLong();
	private volatile long durationMs;
	private volatile Thread worker;
	private volatile Runnable onFinished;
	private volatile float volume = 0.85f;
	private volatile SourceDataLine activeLine;
	private volatile byte[] currentMp3;
	private volatile long startAtMs;

	void onFinished(Runnable runnable) {
		this.onFinished = runnable;
	}

	boolean playing() {
		return playing.get() && !paused.get();
	}

	boolean active() {
		return playing.get();
	}

	long positionMs() {
		return positionMs.get();
	}

	long durationMs() {
		return durationMs;
	}

	void setVolume(float value) {
		volume = Math.clamp(value, 0f, 1f);
		SourceDataLine line = activeLine;
		if (line != null) {
			applyHardwareVolume(line);
		}
	}

	float volume() {
		return volume;
	}

	void play(byte[] mp3, long expectedDurationMs) {
		playFrom(mp3, expectedDurationMs, 0L, false);
	}

	/** Seek within the current track. Restarts decode from the target time. */
	void seek(long ms) {
		byte[] data = currentMp3;
		if (data == null || !playing.get()) {
			return;
		}
		long max = Math.max(0L, durationMs - 40L);
		long target = Math.clamp(ms, 0L, max);
		boolean keepPaused = paused.get();
		playFrom(data, durationMs, target, keepPaused);
	}

	private void playFrom(byte[] mp3, long expectedDurationMs, long fromMs, boolean startPaused) {
		stop(false);
		currentMp3 = mp3;
		durationMs = expectedDurationMs;
		startAtMs = Math.max(0L, fromMs);
		positionMs.set(startAtMs);
		stop.set(false);
		paused.set(startPaused);
		playing.set(true);
		worker = Thread.ofPlatform().daemon().name("YaMusic audio").start(() -> run(mp3, startAtMs));
	}

	void toggle() {
		if (!playing.get()) {
			return;
		}
		paused.set(!paused.get());
	}

	void pause() {
		paused.set(true);
	}

	void resume() {
		if (playing.get()) {
			paused.set(false);
		}
	}

	void stop() {
		stop(true);
	}

	private void stop(boolean clearPlaying) {
		stop.set(true);
		paused.set(false);
		Thread t = worker;
		if (t != null) {
			t.interrupt();
			try {
				t.join(1500L);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}
		worker = null;
		activeLine = null;
		if (clearPlaying) {
			playing.set(false);
			positionMs.set(0L);
			currentMp3 = null;
			startAtMs = 0L;
		}
	}

	private void run(byte[] mp3, long fromMs) {
		try (
			AudioInputStream raw = AudioSystem.getAudioInputStream(new ByteArrayInputStream(mp3))
		) {
			AudioFormat base = raw.getFormat();
			AudioFormat pcm = new AudioFormat(
				AudioFormat.Encoding.PCM_SIGNED,
				base.getSampleRate(),
				16,
				base.getChannels(),
				base.getChannels() * 2,
				base.getSampleRate(),
				false
			);
			try (AudioInputStream decoded = AudioSystem.getAudioInputStream(pcm, raw)) {
				DataLine.Info info = new DataLine.Info(SourceDataLine.class, pcm);
				try (SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info)) {
					line.open(pcm);
					activeLine = line;
					applyHardwareVolume(line);
					line.start();
					byte[] buffer = new byte[4096];
					long bytesPerMs = Math.max(1L, (long) (pcm.getFrameRate() * pcm.getFrameSize() / 1000.0));
					long written = 0L;

					long skipBytes = Math.max(0L, fromMs) * bytesPerMs;
					long skipped = 0L;
					while (skipped < skipBytes && !stop.get()) {
						int want = (int) Math.min(buffer.length, skipBytes - skipped);
						int read = decoded.read(buffer, 0, want);
						if (read < 0) {
							playing.set(false);
							paused.set(false);
							activeLine = null;
							return;
						}
						skipped += read;
					}
					written = skipBytes;
					positionMs.set(written / bytesPerMs);

					int read;
					while (!stop.get() && (read = decoded.read(buffer)) >= 0) {
						while (paused.get() && !stop.get()) {
							line.flush();
							Thread.sleep(40L);
						}
						if (stop.get()) {
							break;
						}
						scalePcm16(buffer, read, volume);
						applyHardwareVolume(line);
						line.write(buffer, 0, read);
						written += read;
						positionMs.set(written / bytesPerMs);
					}
					if (!stop.get()) {
						line.drain();
					}
				}
			}
			boolean finishedClean = !stop.get();
			playing.set(false);
			paused.set(false);
			activeLine = null;
			if (finishedClean) {
				Runnable done = onFinished;
				if (done != null) {
					done.run();
				}
			}
		} catch (Exception e) {
			playing.set(false);
			paused.set(false);
			activeLine = null;
			LOG.warn("Audio playback failed", e);
		}
	}

	/** Software volume — works even when MASTER_GAIN is missing. */
	private static void scalePcm16(byte[] buffer, int length, float volume) {
		float v = Math.clamp(volume, 0f, 1f);
		if (v >= 0.999f) {
			return;
		}
		for (int i = 0; i + 1 < length; i += 2) {
			short sample = (short) ((buffer[i] & 0xFF) | (buffer[i + 1] << 8));
			int scaled = Math.round(sample * v);
			scaled = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, scaled));
			buffer[i] = (byte) scaled;
			buffer[i + 1] = (byte) (scaled >> 8);
		}
	}

	private void applyHardwareVolume(SourceDataLine line) {
		try {
			if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
				FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
				float min = gain.getMinimum();
				float max = Math.min(gain.getMaximum(), 0f);
				// Keep hardware near unity; software scaling does the real work.
				gain.setValue(Math.clamp(0f, min, max));
			}
		} catch (Exception ignored) {
		}
	}

	@Override
	public void close() {
		stop();
	}
}
