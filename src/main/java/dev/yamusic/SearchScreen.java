package dev.yamusic;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Search Yandex Music tracks and play a result (with cover previews). */
final class SearchScreen extends Screen {
	private static final int PANEL_W = 380;
	private static final int PANEL_H = 348;
	private static final int RESULT_ROWS = 5;
	private static final int ROW_H = 36;
	private static final int COVER = 28;
	/** Top of footer block (divider + pages + back). */
	private static final int FOOTER_H = 64;

	private final Screen parent;
	private final AtomicInteger searchGen = new AtomicInteger();
	private int x;
	private int y;
	private EditBox query;
	private McButton searchBtn;
	private McButton prevPage;
	private McButton nextPage;
	private final List<ResultButton> resultButtons = new ArrayList<>();
	private volatile List<YandexApi.Track> results = List.of();
	private volatile String status = "Введи название или исполнителя";
	private volatile boolean searching;
	private int page;

	SearchScreen(Screen parent) {
		super(Component.literal("Поиск"));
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
		this.x = (this.width - PANEL_W) / 2;
		this.y = (this.height - PANEL_H) / 2;
		this.resultButtons.clear();

		this.query = new EditBox(this.font, this.x + 14, this.y + 44, PANEL_W - 108, 20, Component.literal("Запрос"));
		this.query.setMaxLength(120);
		this.query.setHint(Component.literal("Трек или артист…"));
		this.addRenderableWidget(this.query);
		this.setInitialFocus(this.query);

		this.searchBtn = this.addRenderableWidget(
			new McButton(this.x + PANEL_W - 90, this.y + 44, 76, 20, "Найти", this::runSearch).accent(true)
		);

		int row = this.y + 74;
		for (int i = 0; i < RESULT_ROWS; i++) {
			int slot = i;
			ResultButton btn = new ResultButton(this.x + 14, row, PANEL_W - 28, ROW_H, () -> playSlot(slot));
			this.resultButtons.add(btn);
			this.addRenderableWidget(btn);
			row += ROW_H + 4;
		}

		int footerTop = this.y + PANEL_H - FOOTER_H;
		int pageY = footerTop + 8;
		int side = 28;
		this.prevPage = this.addRenderableWidget(
			new McButton(this.x + 14, pageY, side, 20, "◀", () -> setPage(this.page - 1))
		);
		this.nextPage = this.addRenderableWidget(
			new McButton(this.x + PANEL_W - 14 - side, pageY, side, 20, "▶", () -> setPage(this.page + 1))
		);
		this.addRenderableWidget(
			new McButton(this.x + 14, this.y + PANEL_H - 34, PANEL_W - 28, 22, "Назад", this::onClose)
		);

		refreshResults();
	}

	private int pageCount() {
		int n = this.results.size();
		return Math.max(1, (n + RESULT_ROWS - 1) / RESULT_ROWS);
	}

	private void setPage(int next) {
		int max = pageCount() - 1;
		this.page = Math.clamp(next, 0, max);
		refreshResults();
	}

	private void runSearch() {
		String q = this.query.getValue() == null ? "" : this.query.getValue().strip();
		if (q.isEmpty() || this.searching) {
			return;
		}
		this.searching = true;
		this.page = 0;
		this.status = "Ищу…";
		this.results = List.of();
		refreshResults();
		int gen = this.searchGen.incrementAndGet();
		Thread.ofVirtual().name("YaMusic search").start(() -> {
			try {
				List<YandexApi.Track> found = YaMusic.PLAYER.searchTracks(q);
				if (this.searchGen.get() != gen) {
					return;
				}
				this.results = found;
				this.page = 0;
				this.status = found.isEmpty() ? "Ничего не найдено" : ("Найдено: " + found.size());
				Minecraft mc = Minecraft.getInstance();
				if (mc != null) {
					for (YandexApi.Track t : found) {
						CoverCache.request(t.id(), t.coverUrl());
					}
				}
			} catch (Exception e) {
				if (this.searchGen.get() == gen) {
					this.results = List.of();
					this.status = e.getMessage() == null ? "Ошибка поиска" : e.getMessage();
				}
			} finally {
				if (this.searchGen.get() == gen) {
					this.searching = false;
					Minecraft mc = Minecraft.getInstance();
					if (mc != null) {
						mc.execute(this::refreshResults);
					}
				}
			}
		});
	}

	private void playSlot(int slot) {
		int index = this.page * RESULT_ROWS + slot;
		List<YandexApi.Track> list = this.results;
		if (index < 0 || index >= list.size()) {
			return;
		}
		YaMusic.PLAYER.playSearchResults(list, index);
		Minecraft mc = this.minecraft;
		if (mc != null) {
			mc.gui.setScreen(this.parent instanceof MusicScreen ? this.parent : new MusicScreen());
		}
	}

	private void refreshResults() {
		List<YandexApi.Track> list = this.results;
		int pages = pageCount();
		if (this.page >= pages) {
			this.page = Math.max(0, pages - 1);
		}
		int start = this.page * RESULT_ROWS;
		for (int i = 0; i < this.resultButtons.size(); i++) {
			ResultButton btn = this.resultButtons.get(i);
			int index = start + i;
			if (index < list.size()) {
				YandexApi.Track t = list.get(index);
				btn.trackId = t.id();
				btn.title = t.title() == null || t.title().isBlank() ? "Без названия" : t.title();
				btn.artist = t.artist() == null ? "" : t.artist();
				btn.visible = true;
				btn.active = true;
				CoverCache.request(t.id(), t.coverUrl());
			} else {
				btn.trackId = null;
				btn.title = "";
				btn.artist = "";
				btn.visible = false;
				btn.active = false;
			}
		}
		if (this.searchBtn != null) {
			this.searchBtn.active = !this.searching;
		}
		boolean multi = list.size() > RESULT_ROWS;
		if (this.prevPage != null) {
			this.prevPage.visible = multi;
			this.prevPage.active = multi && this.page > 0;
		}
		if (this.nextPage != null) {
			this.nextPage.visible = multi;
			this.nextPage.active = multi && this.page < pages - 1;
		}
	}

	@Override
	public void onClose() {
		Minecraft mc = this.minecraft;
		if (mc != null) {
			mc.gui.setScreen(this.parent);
		}
	}

	@Override
	public void removed() {
		super.removed();
	}

	@Override
	public boolean keyPressed(KeyEvent keyEvent) {
		if (keyEvent.key() == 256) {
			this.onClose();
			return true;
		}
		if (keyEvent.key() == 257 || keyEvent.key() == 335) {
			runSearch();
			return true;
		}
		if (keyEvent.key() == 263 || keyEvent.key() == 265) {
			setPage(this.page - 1);
			return true;
		}
		if (keyEvent.key() == 262 || keyEvent.key() == 264) {
			setPage(this.page + 1);
			return true;
		}
		if (YaMusic.open.matches(keyEvent)) {
			this.onClose();
			return true;
		}
		return super.keyPressed(keyEvent);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (this.results.size() > RESULT_ROWS && vertical != 0.0) {
			setPage(this.page + (vertical < 0.0 ? 1 : -1));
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
		McUi.label(g, this.font, "Поиск", this.x + 14, this.y + 12, McUi.YANDEX, false);
		McUi.label(g, this.font, McUi.clip(this.font, this.status, PANEL_W - 40), this.x + 14, this.y + 24, McUi.MUTED, false);
		McUi.divider(g, this.x + 12, this.y + 36, PANEL_W - 24);

		int footerTop = this.y + PANEL_H - FOOTER_H;
		// Solid footer plate + divider above pagination / Back — no strip through controls.
		g.fill(this.x + 1, footerTop, this.x + PANEL_W - 1, this.y + PANEL_H - 1, McUi.c(McUi.PANEL_INNER));
		McUi.divider(g, this.x + 12, footerTop, PANEL_W - 24);

		if (this.results.size() > RESULT_ROWS) {
			String pageText = "Стр. " + (this.page + 1) + " / " + pageCount();
			int pageY = footerTop + 8;
			McUi.label(
				g, this.font, pageText,
				this.x + (PANEL_W - this.font.width(pageText)) / 2,
				pageY + 6, McUi.MUTED, false
			);
		}

		super.extractRenderState(g, mouseX, mouseY, delta);
	}

	private final class ResultButton extends Button {
		String trackId;
		String title = "";
		String artist = "";

		ResultButton(int x, int y, int w, int h, Runnable action) {
			super(x, y, w, h, Component.empty(), b -> action.run(), DEFAULT_NARRATION);
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
			if (!this.visible) {
				return;
			}
			boolean hovered = this.isHoveredOrFocused() && this.active;
			int bx = this.getX();
			int by = this.getY();
			int bw = this.getWidth();
			int bh = this.getHeight();
			McUi.button(g, bx, by, bw, bh, hovered, this.active);

			int cx = bx + 4;
			int cy = by + (bh - COVER) / 2;
			McUi.inset(g, cx, cy, COVER, COVER);
			if (!CoverCache.draw(g, cx + 1, cy + 1, COVER - 2, this.trackId, 1f)) {
				g.fill(cx + 1, cy + 1, cx + COVER - 1, cy + COVER - 1, McUi.c(0xFF2A2A32));
				McUi.drawIcon(g, IconPack.Kind.SPEAKER, cx + COVER / 2 - 5, cy + COVER / 2 - 5, 10, McUi.MUTED);
			}

			int tx = cx + COVER + 8;
			int textW = bw - (tx - bx) - 10;
			McUi.label(
				g, SearchScreen.this.font,
				McUi.clip(SearchScreen.this.font, this.title, textW),
				tx, by + 8, McUi.TEXT, false
			);
			if (this.artist != null && !this.artist.isBlank()) {
				McUi.label(
					g, SearchScreen.this.font,
					McUi.clip(SearchScreen.this.font, this.artist, textW),
					tx, by + 20, McUi.MUTED, false
				);
			}
		}
	}
}
