package dev.yamusic;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Dedicated settings panel with a scrollable body. */
final class SettingsScreen extends Screen {
	private static final int PANEL_W = 336;
	private static final int PANEL_H = 300;
	private static final int PAD = 14;
	private static final int ROW_H = 22;
	private static final int ROW_GAP = 6;
	private static final int SECTION_GAP = 16;
	private static final int TINY = 24;
	private static final int TINY_GAP = 4;
	private static final int SCROLL_STEP = 18;

	private final Screen parent;
	private final List<ScrollItem> items = new ArrayList<>();
	private final List<Caption> captions = new ArrayList<>();
	private int x;
	private int y;
	private int viewportTop;
	private int viewportBottom;
	private int contentHeight;
	private int scroll;
	private McButton hudToggle;
	private McButton worldToggle;
	private McButton neighborsToggle;
	private McButton widgetBtn;
	private McButton idleTransparencyValue;
	private McButton serviceBtn;
	private McButton themeBtn;
	private McButton accentBtn;
	private McButton colorBtn;
	private McButton outlineToggle;
	private int accentSwatchContentY;
	private McButton outlineThickValue;
	private McButton outlineOpacityValue;
	private McButton shadowToggle;
	private McButton shadowOffsetValue;
	private McButton shadowOpacityValue;
	private McButton distValue;
	private McButton scaleValue;
	private McButton backBtn;
	private int colorSwatchContentY;

	SettingsScreen(Screen parent) {
		super(Component.literal("Настройки"));
		this.parent = parent;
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
	protected void init() {
		this.items.clear();
		this.captions.clear();
		this.x = (this.width - PANEL_W) / 2;
		this.y = (this.height - PANEL_H) / 2;
		this.viewportTop = this.y + 42;
		this.viewportBottom = this.y + PANEL_H - 46;

		int left = this.x + PAD;
		int w = PANEL_W - PAD * 2;
		int cy = 0;

		addCaption(cy, "Сервис");
		cy += 12;
		this.serviceBtn = addToggle(left, cy, w, () -> {
			MusicService next = LyricSettings.musicService.next();
			YaMusic.PLAYER.switchService(next);
			refresh();
		}).accent(true);

		cy += ROW_H + SECTION_GAP;
		addCaption(cy, "Оформление");
		cy += 12;
		this.themeBtn = addToggle(left, cy, w, () -> {
			LyricSettings.cycleUiMode();
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.accentSwatchContentY = cy;
		this.accentBtn = addToggle(left, cy, w - 30, () -> {
			LyricSettings.cycleUiAccent();
			refresh();
		}).accent(true);

		cy += ROW_H + SECTION_GAP;
		addCaption(cy, "Отображение");
		cy += 12;
		this.hudToggle = addToggle(left, cy, w, () -> {
			LyricSettings.setHudEnabled(!LyricSettings.hudEnabled);
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.worldToggle = addToggle(left, cy, w, () -> {
			LyricSettings.setWorldEnabled(!LyricSettings.worldEnabled);
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.neighborsToggle = addToggle(left, cy, w, () -> {
			LyricSettings.setNeighbors(!LyricSettings.karaokeNeighbors);
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.widgetBtn = addToggle(left, cy, w, () -> {
			YaMusic.switchHud();
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.idleTransparencyValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeIdleTransparency(-1); refresh(); },
			() -> { LyricSettings.nudgeIdleTransparency(1); refresh(); });

		cy += ROW_H + SECTION_GAP;
		addCaption(cy, "Цвет текста");
		cy += 12;
		this.colorSwatchContentY = cy;
		this.colorBtn = addToggle(left, cy, w - 30, () -> {
			LyricSettings.cycleColor();
			refresh();
		}).accent(true);

		cy += ROW_H + SECTION_GAP;
		addCaption(cy, "Обводка");
		cy += 12;
		this.outlineToggle = addToggle(left, cy, w, () -> {
			LyricSettings.setTextOutline(!LyricSettings.textOutline);
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.outlineThickValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeOutlineThickness(-1); refresh(); },
			() -> { LyricSettings.nudgeOutlineThickness(1); refresh(); });
		cy += ROW_H + ROW_GAP;
		this.outlineOpacityValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeOutlineOpacity(-0.1f); refresh(); },
			() -> { LyricSettings.nudgeOutlineOpacity(0.1f); refresh(); });

		cy += ROW_H + SECTION_GAP;
		addCaption(cy, "Тень");
		cy += 12;
		this.shadowToggle = addToggle(left, cy, w, () -> {
			LyricSettings.setTextShadow(!LyricSettings.textShadow);
			refresh();
		});
		cy += ROW_H + ROW_GAP;
		this.shadowOffsetValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeShadowOffset(-1); refresh(); },
			() -> { LyricSettings.nudgeShadowOffset(1); refresh(); });
		cy += ROW_H + ROW_GAP;
		this.shadowOpacityValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeShadowOpacity(-0.1f); refresh(); },
			() -> { LyricSettings.nudgeShadowOpacity(0.1f); refresh(); });

		cy += ROW_H + SECTION_GAP;
		addCaption(cy, "3D · дистанция и размер");
		cy += 12;
		this.distValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeDistance(-2.0); refresh(); },
			() -> { LyricSettings.nudgeDistance(2.0); refresh(); });
		cy += ROW_H + ROW_GAP;
		this.scaleValue = addStepper(left, cy, w,
			() -> { LyricSettings.nudgeScale(-0.15f); refresh(); },
			() -> { LyricSettings.nudgeScale(0.15f); refresh(); });

		this.contentHeight = cy + ROW_H + 8;
		this.scroll = Math.clamp(this.scroll, 0, maxScroll());

		this.backBtn = addBtn(left, this.y + PANEL_H - 34, w, 22, "Назад", this::onClose);

		refresh();
		applyScroll();
	}

	private void addCaption(int contentY, String text) {
		this.captions.add(new Caption(contentY, text));
	}

	private McButton addToggle(int x, int contentY, int w, Runnable action) {
		McButton b = addBtn(x, this.viewportTop + contentY, w, ROW_H, "", action).center(false);
		this.items.add(new ScrollItem(b, contentY, ROW_H));
		return b;
	}

	private McButton addStepper(int left, int contentY, int w, Runnable minus, Runnable plus) {
		int valueW = w - TINY * 2 - TINY_GAP * 2;
		McButton minusBtn = addBtn(left, this.viewportTop + contentY, TINY, ROW_H, "−", minus);
		McButton value = addBtn(left + TINY + TINY_GAP, this.viewportTop + contentY, valueW, ROW_H, "", () -> {
		});
		value.active = false;
		McButton plusBtn = addBtn(left + TINY + TINY_GAP + valueW + TINY_GAP, this.viewportTop + contentY, TINY, ROW_H, "+", plus);
		this.items.add(new ScrollItem(minusBtn, contentY, ROW_H));
		this.items.add(new ScrollItem(value, contentY, ROW_H));
		this.items.add(new ScrollItem(plusBtn, contentY, ROW_H));
		return value;
	}

	private McButton addBtn(int x, int y, int w, int h, String label, Runnable action) {
		McButton b = new McButton(x, y, w, h, label, action);
		return this.addRenderableWidget(b);
	}

	private int maxScroll() {
		int view = Math.max(1, this.viewportBottom - this.viewportTop);
		return Math.max(0, this.contentHeight - view);
	}

	private void setScroll(int value) {
		this.scroll = Math.clamp(value, 0, maxScroll());
		applyScroll();
	}

	private void applyScroll() {
		for (ScrollItem item : this.items) {
			int screenY = this.viewportTop + item.contentY - this.scroll;
			item.widget.setY(screenY);
			// Fully inside the viewport — never let rows bleed under the footer strip.
			item.widget.visible = screenY >= this.viewportTop && screenY + item.height <= this.viewportBottom;
		}
		disableReadout(this.idleTransparencyValue);
		disableReadout(this.outlineThickValue);
		disableReadout(this.outlineOpacityValue);
		disableReadout(this.shadowOffsetValue);
		disableReadout(this.shadowOpacityValue);
		disableReadout(this.distValue);
		disableReadout(this.scaleValue);
		if (this.backBtn != null) {
			this.backBtn.visible = true;
			this.backBtn.setY(this.y + PANEL_H - 34);
		}
	}

	private static void disableReadout(McButton button) {
		if (button != null) {
			button.active = false;
		}
	}

	private void refresh() {
		if (this.serviceBtn != null) {
			this.serviceBtn.setLabel("Музыка: " + LyricSettings.musicService.label);
			this.serviceBtn.accent(true);
		}
		if (this.themeBtn != null) {
			this.themeBtn.setLabel("Тема: " + LyricSettings.uiMode.label);
			this.themeBtn.accent(false);
		}
		if (this.accentBtn != null) {
			this.accentBtn.setLabel("Акцент: " + LyricSettings.uiAccent.label);
			this.accentBtn.accent(true);
		}
		if (this.hudToggle != null) {
			this.hudToggle.setLabel("Строки под виджетом: " + onOff(LyricSettings.hudEnabled));
			this.hudToggle.accent(LyricSettings.hudEnabled);
		}
		if (this.worldToggle != null) {
			this.worldToggle.setLabel("Текст в мире: " + onOff(LyricSettings.worldEnabled));
			this.worldToggle.accent(LyricSettings.worldEnabled);
		}
		if (this.neighborsToggle != null) {
			this.neighborsToggle.setLabel("Соседние строки: " + onOff(LyricSettings.karaokeNeighbors));
			this.neighborsToggle.accent(LyricSettings.karaokeNeighbors);
		}
		if (this.widgetBtn != null) {
			this.widgetBtn.setLabel("Виджет плеера: " + onOff(YaMusic.visible));
			this.widgetBtn.accent(YaMusic.visible);
		}
		if (this.idleTransparencyValue != null) {
			this.idleTransparencyValue.setLabel("Прозрачность в покое  " + LyricSettings.idleTransparency + "%");
		}
		if (this.colorBtn != null) {
			this.colorBtn.setLabel("Цвет текста: " + LyricSettings.colorMode.label);
			this.colorBtn.accent(true);
		}
		if (this.outlineToggle != null) {
			this.outlineToggle.setLabel("Обводка: " + onOff(LyricSettings.textOutline));
			this.outlineToggle.accent(LyricSettings.textOutline);
		}
		if (this.outlineThickValue != null) {
			this.outlineThickValue.setLabel("Толщина  " + LyricSettings.outlineThickness + "px");
		}
		if (this.outlineOpacityValue != null) {
			this.outlineOpacityValue.setLabel("Яркость  " + LyricSettings.opacityLabel(LyricSettings.outlineOpacity));
		}
		if (this.shadowToggle != null) {
			this.shadowToggle.setLabel("Тень: " + onOff(LyricSettings.textShadow));
			this.shadowToggle.accent(LyricSettings.textShadow);
		}
		if (this.shadowOffsetValue != null) {
			this.shadowOffsetValue.setLabel("Смещение  " + LyricSettings.shadowOffset + "px");
		}
		if (this.shadowOpacityValue != null) {
			this.shadowOpacityValue.setLabel("Яркость  " + LyricSettings.opacityLabel(LyricSettings.shadowOpacity));
		}
		if (this.distValue != null) {
			this.distValue.setLabel("Дистанция  " + (int) Math.round(LyricSettings.worldDistance));
		}
		if (this.scaleValue != null) {
			this.scaleValue.setLabel("Размер  " + LyricSettings.scaleLabel());
		}
		applyScroll();
	}

	private static String onOff(boolean v) {
		return v ? "Вкл" : "Выкл";
	}

	@Override
	public void onClose() {
		Minecraft mc = this.minecraft;
		if (mc != null) {
			mc.gui.setScreen(this.parent);
		}
	}

	@Override
	public boolean keyPressed(KeyEvent keyEvent) {
		if (YaMusic.open.matches(keyEvent) || keyEvent.key() == 256) {
			this.onClose();
			return true;
		}
		if (keyEvent.key() == 265) {
			setScroll(this.scroll - SCROLL_STEP);
			return true;
		}
		if (keyEvent.key() == 264) {
			setScroll(this.scroll + SCROLL_STEP);
			return true;
		}
		if (YaMusic.lyrics.matches(keyEvent)) {
			YaMusic.switchWorldLyrics();
			refresh();
			return true;
		}
		return super.keyPressed(keyEvent);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (maxScroll() > 0 && mouseX >= this.x && mouseX <= this.x + PANEL_W
			&& mouseY >= this.viewportTop && mouseY <= this.viewportBottom) {
			setScroll(this.scroll - (int) Math.signum(vertical) * SCROLL_STEP);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		this.extractBlurredBackground(g);
		g.fill(0, 0, this.width, this.height, McUi.SCRIM);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		McUi.panel(g, this.x, this.y, PANEL_W, PANEL_H);
		McUi.label(g, this.font, "Настройки", this.x + PAD, this.y + 12, McUi.YANDEX, false);
		McUi.label(g, this.font, "Сервис, тема и отображение", this.x + PAD, this.y + 24, McUi.MUTED, false);
		McUi.divider(g, this.x + 12, this.y + 36, PANEL_W - 24);

		boolean scissor = false;
		try {
			g.enableScissor(this.x + 8, this.viewportTop, this.x + PANEL_W - 8, this.viewportBottom);
			scissor = true;
		} catch (Throwable ignored) {
		}

		for (Caption caption : this.captions) {
			int sy = this.viewportTop + caption.contentY - this.scroll;
			if (sy >= this.viewportTop && sy + 10 <= this.viewportBottom) {
				McUi.label(g, this.font, caption.text, this.x + PAD, sy, McUi.MUTED, false);
			}
		}

		drawSwatch(g, this.accentSwatchContentY, LyricSettings.uiAccent.argb());
		drawSwatch(g, this.colorSwatchContentY, LyricSettings.colorArgb(YaMusic.PLAYER.state()));

		if (this.backBtn != null) {
			this.backBtn.visible = false;
		}
		super.extractRenderState(g, mouseX, mouseY, delta);
		if (this.backBtn != null) {
			this.backBtn.visible = true;
		}

		if (scissor) {
			try {
				g.disableScissor();
			} catch (Throwable ignored) {
			}
		}

		// Solid footer so nothing from the scroll list shows under the strip / Back button.
		g.fill(this.x + 1, this.viewportBottom, this.x + PANEL_W - 1, this.y + PANEL_H - 1, McUi.c(McUi.PANEL_INNER));
		McUi.divider(g, this.x + 12, this.viewportBottom, PANEL_W - 24);
		drawScrollbar(g);
		if (this.backBtn != null) {
			boolean hovered = this.backBtn.isHoveredOrFocused() && this.backBtn.active;
			McUi.button(g, this.backBtn.getX(), this.backBtn.getY(), this.backBtn.getWidth(), this.backBtn.getHeight(), hovered, true);
			McUi.label(
				g, this.font, "Назад",
				this.backBtn.getX() + (this.backBtn.getWidth() - this.font.width("Назад")) / 2,
				this.backBtn.getY() + (this.backBtn.getHeight() - 8) / 2,
				McUi.TEXT, false
			);
		}
	}

	private void drawSwatch(GuiGraphicsExtractor g, int contentY, int argb) {
		int swatchY = this.viewportTop + contentY - this.scroll;
		if (swatchY < this.viewportTop || swatchY + ROW_H > this.viewportBottom) {
			return;
		}
		int sx = this.x + PANEL_W - PAD - 18;
		g.fill(sx, swatchY + 3, sx + 18, swatchY + ROW_H - 3, argb);
		g.fill(sx, swatchY + 3, sx + 18, swatchY + 4, McUi.EDGE_LIGHT);
	}

	private void drawScrollbar(GuiGraphicsExtractor g) {
		int max = maxScroll();
		if (max <= 0) {
			return;
		}
		int trackX = this.x + PANEL_W - 8;
		int trackTop = this.viewportTop;
		int trackH = this.viewportBottom - this.viewportTop;
		g.fill(trackX, trackTop, trackX + 3, trackTop + trackH, McUi.c(0xFF2A2A32));
		int thumbH = Math.max(16, trackH * trackH / Math.max(trackH + max, 1));
		int thumbY = trackTop + (int) ((trackH - thumbH) * (this.scroll / (float) max));
		g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, McUi.c(McUi.YANDEX));
	}

	private record ScrollItem(AbstractWidget widget, int contentY, int height) {
	}

	private record Caption(int contentY, String text) {
	}
}
