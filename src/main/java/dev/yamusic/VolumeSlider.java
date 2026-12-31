package dev.yamusic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

final class VolumeSlider extends AbstractSliderButton {
	/** Must match the drawn track, not the whole widget (icon + %). */
	private static final int PAD_LEFT = 16;
	private static final int PAD_RIGHT = 30;
	private static final int KNOB_W = 6;

	VolumeSlider(int x, int y, int w, int h, float volume) {
		super(x, y, w, h, Component.literal("Громкость"), Math.clamp(volume, 0.0, 1.0));
		updateMessage();
	}

	private int barX() {
		return this.getX() + PAD_LEFT;
	}

	private int barW() {
		return Math.max(1, this.getWidth() - PAD_LEFT - PAD_RIGHT);
	}

	private void setValueFromBar(double mouseX) {
		this.setValue((mouseX - this.barX()) / (double) this.barW());
	}

	@Override
	protected void updateMessage() {
		int pct = (int) Math.round(this.value * 100.0);
		this.setMessage(Component.literal("Громкость  " + pct + "%"));
	}

	@Override
	protected void applyValue() {
		YaMusic.PLAYER.setVolume((float) this.value);
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean bl) {
		this.setValueFromBar(event.x());
	}

	@Override
	protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
		this.setValueFromBar(event.x());
	}

	@Override
	public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		boolean hovered = this.isHoveredOrFocused();
		int iconColor = hovered ? McUi.TEXT : McUi.MUTED;
		McUi.drawIcon(g, IconPack.Kind.SPEAKER, this.getX() + 1, this.getY() + (this.getHeight() - 12) / 2, 12, iconColor);

		int barX = this.barX();
		int barW = this.barW();
		int barH = 8;
		int barY = this.getY() + (this.getHeight() - barH) / 2;
		McUi.volumeBar(g, barX, barY, barW, barH, (float) this.value);

		int travel = Math.max(0, barW - KNOB_W);
		int knobX = barX + (int) Math.round(Mth.clamp(this.value, 0.0, 1.0) * travel);
		int knobY = this.getY() + 2;
		int knobH = this.getHeight() - 4;
		g.fill(knobX, knobY, knobX + KNOB_W, knobY + knobH, hovered ? McUi.TEXT_LIGHT : 0xFFE0E0E6);
		g.fill(knobX + 1, knobY + 1, knobX + KNOB_W - 1, knobY + 2, 0x55FFFFFF);
		g.fill(knobX, knobY + knobH - 1, knobX + KNOB_W, knobY + knobH, McUi.EDGE_DARK);

		String pct = (int) Math.round(this.value * 100.0) + "%";
		var font = Minecraft.getInstance().font;
		McUi.label(g, font, pct, this.getX() + this.getWidth() - font.width(pct), this.getY() + (this.getHeight() - 8) / 2, McUi.MUTED, false);
	}
}
