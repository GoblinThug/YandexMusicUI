package dev.yamusic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class YaMusic implements ClientModInitializer {
	static final Player PLAYER = new Player();
	private static final Path SETTING = FabricLoader.getInstance().getConfigDir().resolve("yamusic-hud.txt");
	private static final Path WIDGET_POS = FabricLoader.getInstance().getConfigDir().resolve("yamusic-widget.txt");
	private static final long FADE_HOLD_MS = 2800L;
	private static final long FADE_MS = 1400L;
	static KeyMapping open;
	static KeyMapping previous;
	static KeyMapping toggle;
	static KeyMapping next;
	static KeyMapping lyrics;
	static boolean visible = true;
	private static boolean wasMouseDown;
	private static boolean draggingVolume;
	private static boolean draggingSeek;
	private static boolean wasInWorld;
	private static boolean wasAltDown;
	private static String fadeTrackKey = "";
	private static long fadeHoldUntilMs;

	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("yamusic", "player"));
		open = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.yamusic.open_player",
			InputConstants.Type.KEYBOARD,
			InputConstants.KEY_RSHIFT,
			category
		));
		previous = key("previous", 47, category);
		toggle = key("toggle", 14, category);
		next = key("next", 48, category);
		lyrics = key("lyrics", 76, category); // GLFW_KEY_L
		try {
			if (Files.isRegularFile(SETTING)) {
				visible = !Files.readString(SETTING).strip().equals("off");
			}
		} catch (IOException ignored) {
		}
		LyricOverlay.loadSetting();
		loadWidgetPos();
		IconPack.ensureFolder();
		LyricWorld.register();
		ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> {
			IconPack.reload(minecraft);
			PLAYER.start();
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> PLAYER.close());
		ClientTickEvents.END_CLIENT_TICK.register(YaMusic::tick);
		HudElementRegistry.attachElementBefore(
			VanillaHudElements.CHAT,
			Identifier.fromNamespaceAndPath("yamusic", "now_playing"),
			(guiGraphicsExtractor, deltaTracker) -> {
				Minecraft minecraft = Minecraft.getInstance();
				Player.State state = PLAYER.state();
				boolean hideDebug = minecraft.getDebugOverlay().showDebugScreen();
				if (visible && state.ready() && shouldShowWidget(minecraft) && !hideDebug) {
					int sw = minecraft.getWindow().getGuiScaledWidth();
					int sh = minecraft.getWindow().getGuiScaledHeight();
					MusicScreen.clampWidget(sw, sh);
					boolean altEdit = minecraft.gui.screen() instanceof WidgetDragScreen;
					float alpha = widgetOpacity(state, altEdit);
					MusicScreen.widget(guiGraphicsExtractor, minecraft.font, state, alpha);
					// Karaoke under the widget stays fully opaque regardless of widget fade.
					LyricOverlay.render(guiGraphicsExtractor, minecraft.font, state, sw, sh, 1f);
				}
			}
		);
	}

	private static boolean shouldShowWidget(Minecraft minecraft) {
		Screen screen = minecraft.gui.screen();
		boolean inWorld = minecraft.player != null && minecraft.level != null;
		if (inWorld) {
			return (screen == null || screen instanceof WidgetDragScreen) && !minecraft.gui.hud.isHidden();
		}
		return screen == null || screen instanceof TitleScreen;
	}

	private static KeyMapping key(String name, int code, KeyMapping.Category category) {
		return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.yamusic." + name, code, category));
	}

	static void selectSource(Player.Source source) {
		PLAYER.select(source);
	}

	static void switchHud() {
		visible = !visible;
		if (visible) {
			// Idle fade may already be at 0 — force a full-opacity hold when showing again.
			punchWidgetFade();
		}
		try {
			Files.writeString(SETTING, visible ? "on" : "off");
		} catch (IOException e) {
			message("Не удалось сохранить настройку виджета");
		}
	}

	static void switchLyrics() {
		LyricOverlay.toggle();
		message(LyricOverlay.anyEnabled() ? "Текст песни: вкл" : "Текст песни: выкл");
	}

	static void switchHudLyrics() {
		LyricSettings.setHudEnabled(!LyricSettings.hudEnabled);
		message(LyricSettings.hudEnabled ? "Строки под виджетом: вкл" : "Строки под виджетом: выкл");
	}

	static void switchWorldLyrics() {
		LyricSettings.setWorldEnabled(!LyricSettings.worldEnabled);
		message(LyricSettings.worldEnabled ? "Текст в мире: вкл" : "Текст в мире: выкл");
	}

	static void openSettings(Screen parent) {
		Minecraft.getInstance().gui.setScreen(new SettingsScreen(parent));
	}

	static void openSearch(Screen parent) {
		Minecraft.getInstance().gui.setScreen(new SearchScreen(parent));
	}

	private static void message(String text) {
		Minecraft.getInstance().gui.hud.setOverlayMessage(Component.literal(text), false);
	}

	private static void loadWidgetPos() {
		try {
			if (!Files.isRegularFile(WIDGET_POS)) {
				return;
			}
			String[] parts = Files.readString(WIDGET_POS).strip().split("[,\\s]+");
			if (parts.length >= 2) {
				MusicScreen.widgetX = Integer.parseInt(parts[0]);
				MusicScreen.widgetY = Integer.parseInt(parts[1]);
			}
		} catch (Exception ignored) {
		}
	}

	static void saveWidgetPos() {
		try {
			Files.writeString(WIDGET_POS, MusicScreen.widgetX + "," + MusicScreen.widgetY);
		} catch (IOException ignored) {
		}
	}

	private static void tick(Minecraft minecraft) {
		CoverTexture.update(minecraft, PLAYER.state().art());

		boolean inWorld = minecraft.player != null && minecraft.level != null;
		if (inWorld && !wasInWorld) {
			PLAYER.onEnteredWorld();
		} else if (!inWorld && wasInWorld) {
			PLAYER.onLeftWorld();
		}
		wasInWorld = inWorld;

		Screen screen = minecraft.gui.screen();
		boolean dragScreen = screen instanceof WidgetDragScreen;
		boolean canOpen = minecraft.gui.overlay() == null
			&& (inWorld
				? (screen == null || dragScreen)
				: screen instanceof TitleScreen || screen == null);
		boolean free = inWorld && screen == null && minecraft.gui.overlay() == null;

		updateAltDragScreen(minecraft, inWorld);
		screen = minecraft.gui.screen();
		dragScreen = screen instanceof WidgetDragScreen;
		free = inWorld && screen == null && minecraft.gui.overlay() == null;

		while (open.consumeClick()) {
			if (!canOpen || dragScreen) {
				continue;
			}
			minecraft.gui.setScreen(new MusicScreen());
			canOpen = false;
			free = false;
		}
		consume(previous, Player.Action.PREVIOUS, free);
		consume(toggle, Player.Action.TOGGLE, free);
		consume(next, Player.Action.NEXT, free);

		while (lyrics.consumeClick()) {
			if (free || (screen instanceof MusicScreen) || (!inWorld && screen instanceof TitleScreen)) {
				switchWorldLyrics();
			}
		}

		LyricOverlay.tick(PLAYER.state());

		boolean titleWidget = !inWorld && shouldShowWidget(minecraft) && minecraft.gui.screen() instanceof TitleScreen;
		if (!dragScreen) {
			handleWidgetMouse(minecraft, free || titleWidget);
		}
	}

	/**
	 * Toggle widget edit mode on Alt press (edge). Holding Alt + click is broken on Windows
	 * (Alt drops, mouse re-grabs). Edit mode stays open until Alt/Esc again.
	 */
	private static void updateAltDragScreen(Minecraft minecraft, boolean inWorld) {
		Screen screen = minecraft.gui.screen();
		if (screen instanceof MusicScreen) {
			wasAltDown = WidgetDragScreen.altHeld();
			return;
		}

		boolean alt = WidgetDragScreen.altHeld();
		boolean pressed = alt && !wasAltDown;
		wasAltDown = alt;

		boolean canEdit = inWorld
			&& visible
			&& minecraft.gui.overlay() == null
			&& PLAYER.state().ready();

		if (!pressed || !canEdit) {
			return;
		}

		if (screen instanceof WidgetDragScreen) {
			saveWidgetPos();
			minecraft.gui.setScreen(null);
		} else if (screen == null) {
			punchWidgetFade();
			minecraft.gui.setScreen(new WidgetDragScreen());
			minecraft.mouseHandler.setIgnoreFirstMove();
			minecraft.mouseHandler.resyncMousePosition();
		}
	}

	private static void handleWidgetMouse(Minecraft minecraft, boolean free) {
		boolean down = minecraft.options.keyAttack.isDown();
		if (!free || !visible || !PLAYER.state().ready()) {
			wasMouseDown = down;
			draggingVolume = false;
			draggingSeek = false;
			return;
		}

		double mx = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
		double my = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());

		if (down && !wasMouseDown) {
			int hit = MusicScreen.handleWidgetClick(mx, my, false, false);
			draggingVolume = hit == MusicScreen.HIT_VOLUME;
			draggingSeek = hit == MusicScreen.HIT_SEEK;
		} else if (down && (draggingVolume || draggingSeek)) {
			MusicScreen.handleWidgetClick(mx, my, true, false);
		} else if (!down) {
			if (draggingSeek) {
				PLAYER.scrubEnd();
			}
			draggingVolume = false;
			draggingSeek = false;
		}
		wasMouseDown = down;
	}

	private static void consume(KeyMapping keyMapping, Player.Action action, boolean free) {
		while (keyMapping.consumeClick()) {
			if (!free) {
				continue;
			}
			if (PLAYER.loggedIn()) {
				PLAYER.send(action);
			} else {
				message(MusicScreen.statusText(Player.Status.NEED_AUTH));
			}
		}
	}

	/** Full opacity on track change / Alt, then gently fades to idle transparency. */
	private static float widgetOpacity(Player.State state, boolean forceFull) {
		if (forceFull) {
			return 1f;
		}
		float dim = LyricSettings.idleOpacity();
		if (dim >= 0.999f) {
			return 1f;
		}
		String key = state.title() + '\0' + state.artist() + '\0' + state.duration();
		long now = System.currentTimeMillis();
		if (!key.equals(fadeTrackKey)) {
			fadeTrackKey = key;
			fadeHoldUntilMs = now + FADE_HOLD_MS;
		}
		if (now <= fadeHoldUntilMs) {
			return 1f;
		}
		float t = (now - fadeHoldUntilMs) / (float) FADE_MS;
		if (t >= 1f) {
			return dim;
		}
		t = t * t * (3f - 2f * t);
		return 1f + (dim - 1f) * t;
	}

	private static void punchWidgetFade() {
		fadeHoldUntilMs = System.currentTimeMillis() + FADE_HOLD_MS;
	}
}
