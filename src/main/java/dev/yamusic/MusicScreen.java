package dev.yamusic;

import java.time.Duration;
import java.util.Objects;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

final class MusicScreen extends Screen {
	static final int PANEL_W = 340;
	static final int PANEL_H = 300;
	static final int WIDGET_W = 204;
	static final int WIDGET_H = 72;
	static final int HIT_NONE = 0;
	static final int HIT_VOLUME = 1;
	static final int HIT_SEEK = 2;
	static final int HIT_BUTTON = 3;
	static int widgetX = 8;
	static int widgetY = 8;

	private static final int PAD = 14;
	private static final int GAP = 6;
	private static final int BTN = 26;
	private static final int PLAY = 32;
	private static final int TOP_BTN = 20;
	private static final int COVER = 56;
	private static final int TRACK_H = 78;
	private static final int AUTH_H = 148;
	private static final int ROW_H = 22;
	private static final int SLIDER_H = 16;
	private static final int LOGIN_H = 24;

	private Control prev;
	private Control play;
	private Control forward;
	private Control shuffle;
	private Control like;
	private Control dislike;
	private Control hud;
	private Control settingsBtn;
	private Control searchBtn;
	private Control logout;
	private Control likedSrc;
	private Control waveSrc;
	private VolumeSlider volume;
	private SeekSlider seek;
	private McButton loginYandex;
	private McButton loginSpotify;
	private McButton loginSoundCloud;
	private McButton retry;
	private int x;
	private int y;
	private int contentLeft;
	private int contentW;
	private int trackTop;

	MusicScreen() {
		super(Component.literal("Яндекс Музыка"));
	}

	public boolean isPauseScreen() {
		return false;
	}

	public boolean isInGameUi() {
		return true;
	}

	protected void init() {
		IconPack.reload(Minecraft.getInstance());
		this.x = (this.width - PANEL_W) / 2;
		this.y = (this.height - PANEL_H) / 2;
		this.contentLeft = this.x + PAD;
		this.contentW = PANEL_W - PAD * 2;
		this.trackTop = this.y + 42;

		// Header actions — right-aligned pair.
		this.hud = this.addRenderableWidget(iconBtn(
			this.x + PANEL_W - PAD - TOP_BTN * 2 - GAP, this.y + 10, TOP_BTN, Icon.EYE, hudLabel(), null,
			() -> {
				YaMusic.switchHud();
				this.hud.label(hudLabel());
			}));
		this.addRenderableWidget(iconBtn(
			this.x + PANEL_W - PAD - TOP_BTN, this.y + 10, TOP_BTN, Icon.CROSS, "Закрыть", YaMusic.open,
			this::onClose));

		// Now-playing: seek under title, volume under the whole card — same left edge.
		int textX = this.contentLeft + 8 + COVER + 10;
		int textW = this.contentW - (COVER + 26);
		this.seek = this.addRenderableWidget(new SeekSlider(
			textX, this.trackTop + 38, textW, 20
		));
		int volumeY = this.trackTop + TRACK_H + 6;
		this.volume = this.addRenderableWidget(new VolumeSlider(
			this.contentLeft, volumeY, this.contentW, SLIDER_H, YaMusic.PLAYER.volume()
		));

		// Transport: [prev play next] · [shuffle like dislike] (hidden for SoundCloud guest).
		boolean scGuest = soundCloudGuest();
		int controlsY = volumeY + SLIDER_H + 10;
		int groupGap = scGuest ? 0 : 12;
		int trioMain = BTN * 2 + PLAY + GAP * 2;
		int trioSide = scGuest ? 0 : BTN * 3 + GAP * 2;
		int rowW = trioMain + (scGuest ? 0 : groupGap + trioSide);
		int cx = this.x + (PANEL_W - rowW) / 2;
		int playY = controlsY - (PLAY - BTN) / 2;
		this.prev = this.addRenderableWidget(iconBtn(cx, controlsY, BTN, Icon.PREV, "Назад", YaMusic.previous,
			() -> YaMusic.PLAYER.send(Player.Action.PREVIOUS)));
		cx += BTN + GAP;
		this.play = this.addRenderableWidget(iconBtn(cx, playY, PLAY, Icon.PLAY, "Пауза", YaMusic.toggle,
			() -> YaMusic.PLAYER.send(Player.Action.TOGGLE)));
		cx += PLAY + GAP;
		this.forward = this.addRenderableWidget(iconBtn(cx, controlsY, BTN, Icon.NEXT, "Далее", YaMusic.next,
			() -> YaMusic.PLAYER.send(Player.Action.NEXT)));
		cx += BTN + groupGap;
		this.shuffle = this.addRenderableWidget(iconBtn(cx, controlsY, BTN, Icon.SHUFFLE, "Случайный порядок", null,
			YaMusic.PLAYER::toggleShuffle));
		this.shuffle.filled = YaMusic.PLAYER.shuffle();
		cx += BTN + GAP;
		this.like = this.addRenderableWidget(iconBtn(cx, controlsY, BTN, Icon.HEART, "Любимое", null,
			YaMusic.PLAYER::likeCurrent));
		cx += BTN + GAP;
		this.dislike = this.addRenderableWidget(iconBtn(cx, controlsY, BTN, Icon.CROSS, "Дизлайк", null,
			YaMusic.PLAYER::dislikeCurrent));

		// Search / Settings — equal halves of the content column.
		int actionsY = controlsY + PLAY + 10;
		int half = (this.contentW - GAP) / 2;
		this.searchBtn = this.addRenderableWidget(new Control(
			this, this.contentLeft, actionsY, half, "Поиск", null,
			() -> YaMusic.openSearch(this)
		));
		this.settingsBtn = this.addRenderableWidget(new Control(
			this, this.contentLeft + half + GAP, actionsY, half, "Настройки", null,
			() -> YaMusic.openSettings(this)
		));

		// Sources — equal widths; logout squares the right edge. Hidden for SoundCloud guest.
		int footerY = this.y + PANEL_H - 34;
		int logoutSize = ROW_H;
		int sourceW = (this.contentW - logoutSize - GAP * 2) / 2;
		this.likedSrc = this.addRenderableWidget(new Control(
			this, this.contentLeft, footerY, sourceW, Player.Source.LIKED));
		this.waveSrc = this.addRenderableWidget(new Control(
			this, this.contentLeft + sourceW + GAP, footerY, sourceW, Player.Source.WAVE));
		this.logout = this.addRenderableWidget(iconBtn(
			this.contentLeft + this.contentW - logoutSize, footerY, logoutSize, Icon.LOGOUT, "Выйти", null,
			YaMusic.PLAYER::logout));

		int loginPad = 8;
		int loginX = this.contentLeft + loginPad;
		int loginW = this.contentW - loginPad * 2;
		int loginY1 = this.trackTop + 40;
		int loginY2 = loginY1 + LOGIN_H + GAP;
		MusicService svc = YaMusic.PLAYER.service();
		this.loginYandex = this.addRenderableWidget(
			new McButton(loginX, loginY1, loginW, LOGIN_H, "Войти через Яндекс", () -> {
				YaMusic.PLAYER.switchService(MusicService.YANDEX);
				YaMusic.PLAYER.startBrowserLogin();
			}).accent(svc == MusicService.YANDEX)
		);
		// Spotify login hidden — kept for code compatibility, never shown.
		this.loginSpotify = this.addRenderableWidget(
			new McButton(loginX, loginY2, loginW, LOGIN_H, "Войти через Spotify", () -> {
				YaMusic.PLAYER.switchService(MusicService.SPOTIFY);
				YaMusic.PLAYER.startBrowserLogin();
			}).accent(false)
		);
		this.loginSpotify.visible = false;
		this.loginSpotify.active = false;
		this.loginSoundCloud = this.addRenderableWidget(
			new McButton(loginX, loginY2, loginW, LOGIN_H, "Войти через SoundCloud", () -> {
				YaMusic.PLAYER.switchService(MusicService.SOUNDCLOUD);
				YaMusic.PLAYER.startBrowserLogin();
			}).accent(svc == MusicService.SOUNDCLOUD)
		);
		this.retry = this.addRenderableWidget(
			new McButton(loginX, this.trackTop + TRACK_H + 8, loginW, LOGIN_H, "Перезапустить", YaMusic.PLAYER::retry)
				.accent(true)
		);

		refresh(YaMusic.PLAYER.state());
	}

	private Control iconBtn(int x, int y, int size, Icon icon, String tip, KeyMapping key, Runnable action) {
		return new Control(this, x, y, size, icon, tip, key, action);
	}

	/** SoundCloud guest has no real likes/wave — hide those controls. */
	private static boolean soundCloudGuest() {
		return YaMusic.PLAYER.usingSoundCloud();
	}

	private static String hudLabel() {
		return YaMusic.visible ? "Скрыть виджет" : "Показать виджет";
	}

	public boolean keyPressed(KeyEvent keyEvent) {
		if (YaMusic.open.matches(keyEvent)) {
			this.onClose();
			return true;
		}
		if (YaMusic.previous.matches(keyEvent)) {
			YaMusic.PLAYER.send(Player.Action.PREVIOUS);
			return true;
		}
		if (YaMusic.toggle.matches(keyEvent)) {
			YaMusic.PLAYER.send(Player.Action.TOGGLE);
			return true;
		}
		if (YaMusic.next.matches(keyEvent)) {
			YaMusic.PLAYER.send(Player.Action.NEXT);
			return true;
		}
		if (YaMusic.lyrics.matches(keyEvent)) {
			YaMusic.switchWorldLyrics();
			return true;
		}
		return super.keyPressed(keyEvent);
	}

	private void refresh(Player.State state) {
		boolean ready = state.ready() || state.status() == Player.Status.LOADING;
		boolean error = state.status() == Player.Status.ERROR || state.status() == Player.Status.EMPTY;
		boolean loading = state.status() == Player.Status.LOADING;
		this.play.active = this.forward.active = this.prev.active = ready && !error;
		if (this.shuffle != null) {
			this.shuffle.active = ready && !error;
			this.shuffle.filled = YaMusic.PLAYER.shuffle();
			this.shuffle.label(YaMusic.PLAYER.shuffle() ? "Случайный порядок: вкл" : "Случайный порядок");
		}
		this.like.active = this.dislike.active = state.ready();
		this.play.icon = state.playing() ? Icon.PAUSE : Icon.PLAY;
		this.play.label(state.playing() ? "Пауза" : "Играть");
		this.like.filled = state.liked();
		this.hud.filled = YaMusic.visible;
		boolean auth = !YaMusic.PLAYER.loggedIn()
			|| state.status() == Player.Status.NEED_AUTH
			|| state.status() == Player.Status.ERROR;
		if (this.loginYandex != null && this.loginSpotify != null && this.loginSoundCloud != null) {
			MusicService svc = YaMusic.PLAYER.service();
			this.loginYandex.visible = auth;
			this.loginSpotify.visible = false;
			this.loginSoundCloud.visible = auth;
			this.loginYandex.active = auth;
			this.loginSpotify.active = false;
			this.loginSoundCloud.active = auth;
			this.loginYandex.accent(svc == MusicService.YANDEX);
			this.loginSpotify.accent(false);
			this.loginSoundCloud.accent(svc == MusicService.SOUNDCLOUD);
			this.retry.visible = !auth && error && !loading;
			this.retry.active = !auth && error && !loading;
			this.logout.visible = !auth;
			if (this.settingsBtn != null) {
				this.settingsBtn.visible = !auth;
			}
			if (this.searchBtn != null) {
				this.searchBtn.visible = !auth;
			}
			boolean scGuest = soundCloudGuest();
			if (this.likedSrc != null) {
				this.likedSrc.visible = !auth && !scGuest;
			}
			if (this.waveSrc != null) {
				this.waveSrc.visible = !auth && !scGuest;
			}
			this.prev.visible = !auth && !error;
			this.play.visible = !auth && !error;
			this.forward.visible = !auth && !error;
			if (this.shuffle != null) {
				this.shuffle.visible = !auth && !error && !scGuest;
			}
			this.like.visible = !auth && !error && !scGuest;
			this.dislike.visible = !auth && !error && !scGuest;
			this.volume.visible = !auth && !error;
			if (this.seek != null) {
				this.seek.visible = !auth && !error;
				if (!auth) {
					this.seek.syncFromPlayer();
				}
			}
		}
	}

	static String statusText(Player.Status status) {
		String brand = switch (YaMusic.PLAYER.service()) {
			case SPOTIFY -> "Spotify";
			case SOUNDCLOUD -> "SoundCloud";
			case YANDEX -> "Яндекс Музыка";
		};
		return switch (status) {
			case NEED_AUTH -> "Войди в " + brand;
			case LOADING -> "Загрузка…";
			case EMPTY -> "Нет треков";
			case ERROR -> "Ошибка API";
			case READY -> brand;
		};
	}

	private static String track(Player.State state) {
		return state.title().isBlank() ? "Без названия" : state.title();
	}

	private static String artist(Player.State state) {
		return state.artist().isBlank() ? "Яндекс Музыка" : state.artist();
	}

	static void clampWidget(int screenW, int screenH) {
		widgetX = Math.clamp(widgetX, 0, Math.max(0, screenW - WIDGET_W));
		widgetY = Math.clamp(widgetY, 0, Math.max(0, screenH - WIDGET_H));
	}

	static boolean hitWidget(double mx, double my) {
		return mx >= widgetX && mx < widgetX + WIDGET_W && my >= widgetY && my < widgetY + WIDGET_H;
	}

	static void widget(GuiGraphicsExtractor g, Font font, Player.State state, float alpha) {
		McUi.withAlpha(alpha, () -> widgetBody(g, font, state));
	}

	private static void widgetBody(GuiGraphicsExtractor g, Font font, Player.State state) {
		int x = widgetX;
		int y = widgetY;
		McUi.softPanel(g, x, y, WIDGET_W, WIDGET_H);

		int art = 48;
		McUi.cover(g, x + 10, y + 12, art, state.art());
		if (!state.playing()) {
			g.fill(x + 12, y + 14, x + 8 + art, y + 10 + art, McUi.c(0x99000000));
			McUi.drawIcon(g, IconPack.Kind.PAUSE, x + 10 + art / 2 - 6, y + 12 + art / 2 - 6, 12, 0xFFFFFFFF);
		}

		int tx = x + 68;
		int textW = WIDGET_W - 78;
		McUi.label(g, font, McUi.clip(font, track(state), textW), tx, y + 14, McUi.TEXT, false);
		McUi.label(g, font, McUi.clip(font, artist(state), textW), tx, y + 26, McUi.MUTED, false);

		boolean scGuest = soundCloudGuest();
		float progress = state.duration() <= 0L ? 0f : (float) state.elapsed() / (float) state.duration();
		int seekW = scGuest ? textW : textW - 40;
		McUi.seekBar(g, tx, y + 38, seekW, 7, progress, false);

		McUi.drawIcon(g, IconPack.Kind.SPEAKER, tx, y + 52, 10, McUi.MUTED);
		McUi.volumeBar(g, tx + 12, y + 53, 72, 7, state.volume());

		if (!scGuest) {
			int bx = x + WIDGET_W - 44;
			McUi.button(g, bx, y + 48, 16, 16, false, true);
			McUi.drawIcon(g, state.liked() ? IconPack.Kind.HEART_ON : IconPack.Kind.HEART, bx + 2, y + 50, 12,
				state.liked() ? McUi.YANDEX : McUi.TEXT);
			McUi.button(g, bx + 20, y + 48, 16, 16, false, true);
			McUi.drawIcon(g, IconPack.Kind.CROSS, bx + 22, y + 50, 12, McUi.TEXT);
		}
	}

	/**
	 * @return {@link #HIT_VOLUME}, {@link #HIT_SEEK}, {@link #HIT_BUTTON}, or {@link #HIT_NONE}.
	 */
	static int handleWidgetClick(double mx, double my, boolean drag, boolean allowMove) {
		Player.State state = YaMusic.PLAYER.state();
		if (!state.ready()) {
			return HIT_NONE;
		}
		int x = widgetX;
		int y = widgetY;
		int tx = x + 68;
		int textW = WIDGET_W - 78;
		boolean scGuest = soundCloudGuest();
		int seekX = tx;
		int seekY = y + 38;
		int seekW = scGuest ? textW : textW - 40;
		if (mx >= seekX - 4 && mx <= seekX + seekW + 4 && my >= seekY - 8 && my <= seekY + 14) {
			YaMusic.PLAYER.scrub((float) ((mx - seekX) / Math.max(1, seekW)));
			return HIT_SEEK;
		}
		int volX = x + 80;
		int volY = y + 53;
		int volW = 72;
		if (mx >= volX - 8 && mx <= volX + volW + 4 && my >= volY - 6 && my <= volY + 14) {
			YaMusic.PLAYER.setVolume((float) ((mx - volX) / volW));
			return HIT_VOLUME;
		}
		if (drag) {
			return HIT_NONE;
		}
		if (!scGuest) {
			int bx = x + WIDGET_W - 44;
			if (mx >= bx && mx < bx + 16 && my >= y + 48 && my < y + 64) {
				YaMusic.PLAYER.likeCurrent();
				return HIT_BUTTON;
			}
			if (mx >= bx + 20 && mx < bx + 36 && my >= y + 48 && my < y + 64) {
				YaMusic.PLAYER.dislikeCurrent();
				return HIT_BUTTON;
			}
		}
		return allowMove && hitWidget(mx, my) ? HIT_BUTTON : HIT_NONE;
	}

	public void extractBackground(GuiGraphicsExtractor g, int n, int n2, float f) {
		this.extractBlurredBackground(g);
		g.fill(0, 0, this.width, this.height, McUi.SCRIM);
	}

	public void extractRenderState(GuiGraphicsExtractor g, int n, int n2, float f) {
		Player.State state = YaMusic.PLAYER.state();
		this.refresh(state);
		McUi.panel(g, this.x, this.y, PANEL_W, PANEL_H);

		String brand = switch (YaMusic.PLAYER.service()) {
			case SPOTIFY -> "Spotify";
			case SOUNDCLOUD -> "SoundCloud";
			case YANDEX -> "Яндекс Музыка";
		};
		McUi.label(g, this.font, brand, this.contentLeft, this.y + 12, McUi.YANDEX, false);
		String account = state.account() == null || state.account().isBlank() ? "гость" : state.account();
		String subtitle = switch (state.status()) {
			case READY -> account;
			case LOADING -> "Загрузка…";
			case NEED_AUTH -> "Нужен вход";
			case EMPTY -> "Пусто";
			case ERROR -> "Ошибка";
		};
		McUi.label(g, this.font, McUi.clip(this.font, subtitle, this.contentW - TOP_BTN * 2 - GAP - 8),
			this.contentLeft, this.y + 24, McUi.MUTED, false);
		McUi.divider(g, this.x + 12, this.y + 36, PANEL_W - 24);

		boolean auth = !YaMusic.PLAYER.loggedIn()
			|| state.status() == Player.Status.NEED_AUTH
			|| state.status() == Player.Status.ERROR;
		if (auth) {
			McUi.inset(g, this.contentLeft, this.trackTop, this.contentW, AUTH_H);
			YandexApi.DeviceCode code = state.deviceCode();
			McUi.label(g, this.font, "Выбери сервис и войди", this.contentLeft + 10, this.trackTop + 10, McUi.TEXT, false);
			String tip;
			if (code != null) {
				tip = "Код: " + code.userCode() + " · подтверди в браузере";
			} else if (state.status() == Player.Status.ERROR && state.message() != null && !state.message().isBlank()) {
				tip = state.message();
			} else if (state.message() != null && !state.message().isBlank()
				&& state.status() == Player.Status.NEED_AUTH) {
				tip = state.message();
			} else {
				tip = switch (YaMusic.PLAYER.service()) {
					case SPOTIFY -> "Нужен Spotify Premium и открытый клиент";
					case SOUNDCLOUD -> "Без приложения · звук сразу в моде";
					case YANDEX -> "Яндекс · вход через браузер";
				};
			}
			McUi.label(g, this.font, McUi.clip(this.font, tip, this.contentW - 20),
				this.contentLeft + 10, this.trackTop + 26, McUi.MUTED, false);
		} else if (state.ready() || state.status() == Player.Status.LOADING) {
			McUi.inset(g, this.contentLeft, this.trackTop, this.contentW, TRACK_H);
			McUi.cover(g, this.contentLeft + 8, this.trackTop + 11, COVER, state.art());

			int tx = this.contentLeft + 8 + COVER + 10;
			int textW = this.contentW - (COVER + 26);
			McUi.label(g, this.font, McUi.clip(this.font, track(state), textW), tx, this.trackTop + 12, McUi.TEXT, false);
			McUi.label(g, this.font, McUi.clip(this.font, artist(state), textW), tx, this.trackTop + 26, McUi.MUTED, false);
			String msg = state.message();
			if (msg != null && !msg.isBlank()
				&& state.status() != Player.Status.LOADING
				&& !msg.equals("Загрузка…")
				&& !msg.equals("Ищу текст…")
				&& !msg.equals("Волна обновлена")
				&& !msg.equals("Перемешиваю волну…")) {
				McUi.label(g, this.font, McUi.clip(this.font, msg, textW), tx, this.trackTop + 60, McUi.YANDEX, false);
			}
		} else {
			McUi.inset(g, this.contentLeft, this.trackTop, this.contentW, TRACK_H);
			McUi.label(g, this.font, statusText(state.status()), this.contentLeft + 10, this.trackTop + 18, McUi.TEXT, false);
			String tip = state.message() == null || state.message().isBlank()
				? (soundCloudGuest() ? "Открой Поиск и выбери трек" : "Выбери Любимое или Мою волну")
				: state.message();
			McUi.label(g, this.font, McUi.clip(this.font, tip, this.contentW - 20),
				this.contentLeft + 10, this.trackTop + 34, McUi.MUTED, false);
			if (state.status() == Player.Status.ERROR) {
				McUi.label(g, this.font, "Нажми «Перезапустить» ниже", this.contentLeft + 10, this.trackTop + 50, McUi.YANDEX, false);
			}
		}

		if (!auth) {
			McUi.divider(g, this.x + 12, this.y + PANEL_H - 44, PANEL_W - 24);
		}
		super.extractRenderState(g, n, n2, f);
	}

	enum Icon {
		PREV,
		PLAY,
		PAUSE,
		NEXT,
		SHUFFLE,
		HEART,
		CROSS,
		EYE,
		SPEAKER,
		LOGOUT
	}

	private final class Control extends Button {
		private Player.Source source;
		Icon icon;
		boolean filled;
		private final boolean textToggle;
		private final KeyMapping key;
		final MusicScreen this$0;

		Control(MusicScreen screen, int n, int n2, int n3, Player.Source source) {
			super(n, n2, n3, ROW_H, Component.literal(source.label), button -> YaMusic.selectSource(source), DEFAULT_NARRATION);
			Objects.requireNonNull(screen);
			this.this$0 = screen;
			this.source = source;
			this.icon = null;
			this.textToggle = false;
			this.key = null;
		}

		Control(MusicScreen screen, int n, int n2, int size, Icon icon, String tip, KeyMapping key, Runnable runnable) {
			super(n, n2, size, size, Component.literal(tip), button -> runnable.run(), DEFAULT_NARRATION);
			Objects.requireNonNull(screen);
			this.this$0 = screen;
			this.icon = icon;
			this.textToggle = false;
			this.key = key;
			this.label(tip);
		}

		Control(MusicScreen screen, int n, int n2, int width, String tip, KeyMapping key, Runnable runnable) {
			super(n, n2, width, 22, Component.literal(tip), button -> runnable.run(), DEFAULT_NARRATION);
			Objects.requireNonNull(screen);
			this.this$0 = screen;
			this.icon = null;
			this.textToggle = true;
			this.key = key;
			this.label(tip);
		}

		void label(String object) {
			this.setMessage(Component.literal(object));
			if (this.key != null && !this.key.isUnbound()) {
				object = object + "  ·  " + this.key.getTranslatedKeyMessage().getString();
			}
			this.setTooltip(Tooltip.create(Component.literal(object)));
			this.setTooltipDelay(Duration.ofMillis(280L));
		}

		protected void extractContents(GuiGraphicsExtractor g, int n, int n2, float f) {
			boolean hovered = this.isHoveredOrFocused() && this.active;
			int bx = this.getX();
			int by = this.getY();
			int bw = this.getWidth();
			int bh = this.getHeight();
			if (this.source != null) {
				boolean selected = YaMusic.PLAYER.mode() == this.source;
				if (selected) {
					McUi.accentButton(g, bx, by, bw, bh, hovered, this.active);
					McUi.label(
						g, this.this$0.font, this.source.label,
						bx + (bw - this.this$0.font.width(this.source.label)) / 2,
						by + (bh - 8) / 2, McUi.ON_ACCENT, false
					);
				} else {
					McUi.button(g, bx, by, bw, bh, hovered, this.active);
					McUi.label(
						g, this.this$0.font, this.source.label,
						bx + (bw - this.this$0.font.width(this.source.label)) / 2,
						by + (bh - 8) / 2, McUi.TEXT, false
					);
				}
				return;
			}
			if (this.textToggle) {
				String text = this.getMessage().getString();
				if (this.filled) {
					McUi.accentButton(g, bx, by, bw, bh, hovered, true);
				} else {
					McUi.button(g, bx, by, bw, bh, hovered, this.active);
				}
				int color = this.active ? (this.filled ? McUi.ON_ACCENT : McUi.TEXT) : McUi.MUTED;
				McUi.label(
					g, this.this$0.font, text,
					bx + (bw - this.this$0.font.width(text)) / 2,
					by + (bh - 8) / 2, color, false
				);
				return;
			}
			boolean accent = this == this.this$0.play
				|| (this == this.this$0.like && this.filled)
				|| (this == this.this$0.shuffle && this.filled);
			McUi.roundButton(g, bx, by, bw, hovered, this.active, accent);
			int color = this.active ? (accent ? McUi.ON_ACCENT : McUi.TEXT) : McUi.MUTED;
			int size = Math.max(12, Math.min(bw, bh) - 10);
			int ix = bx + (bw - size) / 2;
			int iy = by + (bh - size) / 2;
			IconPack.Kind kind = switch (this.icon) {
				case PREV -> IconPack.Kind.PREV;
				case PLAY -> IconPack.Kind.PLAY;
				case PAUSE -> IconPack.Kind.PAUSE;
				case NEXT -> IconPack.Kind.NEXT;
				case SHUFFLE -> IconPack.Kind.SHUFFLE;
				case HEART -> this.filled ? IconPack.Kind.HEART_ON : IconPack.Kind.HEART;
				case CROSS -> IconPack.Kind.CROSS;
				case EYE -> this.filled ? IconPack.Kind.EYE : IconPack.Kind.EYE_OFF;
				case SPEAKER -> IconPack.Kind.SPEAKER;
				case LOGOUT -> IconPack.Kind.LOGOUT;
			};
			McUi.drawIcon(g, kind, ix, iy, size, color);
		}
	}
}
