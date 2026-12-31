package dev.yamusic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Progress scrubber — same interaction model as {@link VolumeSlider}. */
final class SeekSlider extends AbstractSliderButton {
	private static final int KNOB_W = 6;
	private boolean scrubbing;

	SeekSlider(int x, int y, int w, int h) {
		super(x, y, w, h, Component.literal("Перемотка"), 0.0);
		syncFromPlayer(true);
	}

	void syncFromPlayer() {
		syncFromPlayer(false);
	}

	private void syncFromPlayer(boolean force) {
		if (this.scrubbing && !force) {
			return;
		}
		Player.State state = YaMusic.PLAYER.state();
		if (state.duration() <= 0L) {
			this.setValue(0.0);
			return;
		}
		this.setValue(Mth.clamp((double) state.elapsed() / (double) state.duration(), 0.0, 1.0));
	}

	private void scrubTo(double mouseX) {
		this.setValue((mouseX - this.getX()) / (double) Math.max(1, this.getWidth()));
		YaMusic.PLAYER.scrub((float) this.value);
	}

	@Override
	protected void updateMessage() {
		Player.State state = YaMusic.PLAYER.state();
		if (state.duration() <= 0L) {
			this.setMessage(Component.literal("—:—"));
			return;
		}
		long pos = Math.round(this.value * Math.max(0L, state.duration() - 1L));
		this.setMessage(Component.literal(clock(pos) + " / " + clock(state.duration())));
	}

	@Override
	protected void applyValue() {
		// Scrubbing is driven from click/drag so we can commit on release.
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean bl) {
		this.scrubbing = true;
		scrubTo(event.x());
		updateMessage();
	}

	@Override
	protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
		this.scrubbing = true;
		scrubTo(event.x());
		updateMessage();
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		if (this.scrubbing) {
			this.scrubbing = false;
			YaMusic.PLAYER.scrubEnd();
			syncFromPlayer(true);
			updateMessage();
		}
		super.onRelease(event);
	}

	@Override
	public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		if (!this.scrubbing) {
			syncFromPlayer();
			updateMessage();
		}
		boolean hovered = this.isHoveredOrFocused() || this.scrubbing;
		boolean canSeek = YaMusic.PLAYER.state().duration() > 0L;
		this.active = canSeek;

		int barH = 6;
		int barY = this.getY() + 1;
		McUi.seekBar(g, this.getX(), barY, this.getWidth(), barH, (float) this.value, hovered && canSeek);

		var font = Minecraft.getInstance().font;
		String label = this.getMessage().getString();
		McUi.label(
			g, font, label,
			this.getX() + this.getWidth() - font.width(label),
			this.getY() + barH + 3,
			McUi.MUTED, false
		);
	}

	private static String clock(long ms) {
		long s = Math.max(0L, ms) / 1000L;
		return s / 60L + ":" + (s % 60L < 10L ? "0" : "") + s % 60L;
	}
}
