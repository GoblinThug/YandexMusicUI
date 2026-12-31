package dev.yamusic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Minecraft Button with YaMusic McUi chrome instead of the vanilla widget texture. */
final class McButton extends Button {
	String label;
	boolean accent;
	boolean center = true;

	McButton(int x, int y, int w, int h, String label, Runnable action) {
		super(x, y, w, h, Component.literal(label), b -> action.run(), DEFAULT_NARRATION);
		this.label = label;
	}

	McButton accent(boolean value) {
		this.accent = value;
		return this;
	}

	McButton center(boolean value) {
		this.center = value;
		return this;
	}

	void setLabel(String text) {
		this.label = text;
		this.setMessage(Component.literal(text));
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		boolean hovered = this.isHoveredOrFocused() && this.active;
		int bx = this.getX();
		int by = this.getY();
		int bw = this.getWidth();
		int bh = this.getHeight();
		if (this.accent && this.active) {
			McUi.accentButton(g, bx, by, bw, bh, hovered, true);
		} else {
			McUi.button(g, bx, by, bw, bh, hovered, this.active);
		}
		Font font = Minecraft.getInstance().font;
		int color = this.active ? (this.accent ? McUi.ON_ACCENT : McUi.TEXT) : McUi.MUTED;
		int tx = this.center
			? bx + (bw - font.width(this.label)) / 2
			: bx + 8;
		int ty = by + (bh - 8) / 2;
		McUi.label(g, font, this.label, tx, ty, color, false);
	}
}
