package dev.yamusic;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Edit mode for moving the HUD widget. Opened/closed by toggling Alt (hold-Alt is unreliable
 * on Windows because Alt+click drops the key and re-grabs the mouse).
 */
final class WidgetDragScreen extends Screen {
	private boolean draggingWidget;
	private boolean draggingVolume;
	private boolean draggingSeek;
	private double dragOffsetX;
	private double dragOffsetY;

	WidgetDragScreen() {
		super(Component.empty());
	}

	static boolean altHeld() {
		return InputConstants.isKeyDown(InputConstants.KEY_LALT)
			|| InputConstants.isKeyDown(InputConstants.KEY_RALT);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public boolean isInGameUi() {
		return true;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		Minecraft mc = this.minecraft;
		if (mc == null) {
			return;
		}
		int x = MusicScreen.widgetX;
		int y = MusicScreen.widgetY;
		int w = MusicScreen.WIDGET_W;
		int h = MusicScreen.WIDGET_H;
		g.fill(x - 1, y - 1, x + w + 1, y, McUi.YANDEX);
		g.fill(x - 1, y + h, x + w + 1, y + h + 1, McUi.YANDEX);
		g.fill(x - 1, y, x, y + h, McUi.YANDEX);
		g.fill(x + w, y, x + w + 1, y + h, McUi.YANDEX);

		String tip = this.draggingWidget
			? "Отпусти ЛКМ"
			: "ЛКМ — перетащить · Alt или Esc — выход";
		McUi.label(g, mc.font, tip, 8, this.height - 14, McUi.TEXT, false);
	}

	private void onPress(double mx, double my) {
		if (!MusicScreen.hitWidget(mx, my)) {
			this.draggingWidget = false;
			this.draggingVolume = false;
			this.draggingSeek = false;
			return;
		}

		int tx = MusicScreen.widgetX + 68;
		int textW = MusicScreen.WIDGET_W - 78;
		int seekX = tx;
		int seekY = MusicScreen.widgetY + 38;
		int seekW = textW - 40;
		boolean onSeek = mx >= seekX - 4 && mx <= seekX + seekW + 4 && my >= seekY - 8 && my <= seekY + 14;
		int volX = MusicScreen.widgetX + 80;
		int volY = MusicScreen.widgetY + 53;
		boolean onVol = mx >= volX - 8 && mx <= volX + 76 && my >= volY - 6 && my <= volY + 14;
		int bx = MusicScreen.widgetX + MusicScreen.WIDGET_W - 44;
		boolean onLike = mx >= bx && mx < bx + 16 && my >= MusicScreen.widgetY + 48 && my < MusicScreen.widgetY + 64;
		boolean onDislike = mx >= bx + 20 && mx < bx + 36 && my >= MusicScreen.widgetY + 48 && my < MusicScreen.widgetY + 64;

		if (onSeek) {
			this.draggingSeek = true;
			this.draggingVolume = false;
			this.draggingWidget = false;
			YaMusic.PLAYER.scrub((float) ((mx - seekX) / Math.max(1, seekW)));
			return;
		}
		if (onVol) {
			this.draggingVolume = true;
			this.draggingSeek = false;
			this.draggingWidget = false;
			YaMusic.PLAYER.setVolume((float) ((mx - volX) / 72.0));
			return;
		}
		if (onLike) {
			YaMusic.PLAYER.likeCurrent();
			return;
		}
		if (onDislike) {
			YaMusic.PLAYER.dislikeCurrent();
			return;
		}

		this.draggingWidget = true;
		this.draggingVolume = false;
		this.draggingSeek = false;
		this.dragOffsetX = mx - MusicScreen.widgetX;
		this.dragOffsetY = my - MusicScreen.widgetY;
	}

	private void onDrag(double mx, double my) {
		if (this.draggingWidget) {
			MusicScreen.widgetX = (int) Math.round(mx - this.dragOffsetX);
			MusicScreen.widgetY = (int) Math.round(my - this.dragOffsetY);
			MusicScreen.clampWidget(Math.max(1, this.width), Math.max(1, this.height));
		} else if (this.draggingSeek) {
			int seekX = MusicScreen.widgetX + 68;
			int seekW = MusicScreen.WIDGET_W - 78 - 40;
			YaMusic.PLAYER.scrub((float) ((mx - seekX) / Math.max(1, seekW)));
		} else if (this.draggingVolume) {
			int volX = MusicScreen.widgetX + 80;
			YaMusic.PLAYER.setVolume((float) ((mx - volX) / 72.0));
		}
	}

	private void onRelease() {
		if (this.draggingWidget) {
			YaMusic.saveWidgetPos();
		}
		if (this.draggingSeek) {
			YaMusic.PLAYER.scrubEnd();
		}
		this.draggingWidget = false;
		this.draggingVolume = false;
		this.draggingSeek = false;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!isPrimary(event)) {
			return false;
		}
		onPress(event.x(), event.y());
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (!isPrimary(event)) {
			return false;
		}
		if (this.draggingWidget || this.draggingVolume || this.draggingSeek) {
			onDrag(event.x(), event.y());
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (!isPrimary(event)) {
			return false;
		}
		boolean handled = this.draggingWidget || this.draggingVolume || this.draggingSeek;
		onRelease();
		return handled;
	}

	private static boolean isPrimary(MouseButtonEvent event) {
		int b = event.button();
		return b == 0 || b == 1;
	}

	@Override
	public boolean keyPressed(KeyEvent keyEvent) {
		if (keyEvent.key() == 256) {
			this.onClose();
			return true;
		}
		// Alt close is handled by YaMusic edge-toggle — don't close on the same press that opened us.
		return super.keyPressed(keyEvent);
	}

	@Override
	public void removed() {
		if (this.draggingWidget) {
			YaMusic.saveWidgetPos();
		}
		this.draggingWidget = false;
		this.draggingVolume = false;
		this.draggingSeek = false;
		super.removed();
	}
}
