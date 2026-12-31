package dev.yamusic;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Icons: baked into the jar at {@code assets/yamusic/textures/icons/*.png},
 * optionally overridden by {@code config/yamusic/icons/*.png}.
 */
final class IconPack {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("yamusic").resolve("icons");
	private static final Map<Kind, Identifier> OVERRIDES = new EnumMap<>(Kind.class);
	private static final Set<Kind> BUILTIN = EnumSet.noneOf(Kind.class);
	private static boolean ready;

	enum Kind {
		PREV("prev.png"),
		PLAY("play.png"),
		PAUSE("pause.png"),
		NEXT("next.png"),
		HEART("heart.png"),
		HEART_ON("heart_on.png"),
		CROSS("cross.png"),
		EYE("eye.png"),
		EYE_OFF("eye_off.png"),
		SPEAKER("speaker.png"),
		LOGOUT("logout.png"),
		SHUFFLE("shuffle.png");

		final String file;
		final Identifier builtin;

		Kind(String file) {
			this.file = file;
			this.builtin = Identifier.fromNamespaceAndPath("yamusic", "textures/icons/" + file);
		}
	}

	private IconPack() {
	}

	static Path directory() {
		return DIR;
	}

	static void ensureFolder() {
		try {
			Files.createDirectories(DIR);
			Path readme = DIR.resolve("README.txt");
			if (!Files.isRegularFile(readme)) {
				Files.writeString(readme, """
					Опциональный оверрайд иконок (перекрывает те, что вшиты в мод).

					В исходниках мода клади PNG сюда:
					  src/main/resources/assets/yamusic/textures/icons/

					prev.png / play.png / pause.png / next.png / shuffle.png
					heart.png / heart_on.png / cross.png
					eye.png / eye_off.png / speaker.png / logout.png

					После замены в config — переоткрой плеер.
					""".replace("\n", System.lineSeparator()));
			}
		} catch (IOException e) {
			LOG.warn("Cannot create icon folder {}", DIR, e);
		}
	}

	static synchronized void reload(Minecraft minecraft) {
		ensureFolder();
		for (Identifier old : OVERRIDES.values()) {
			minecraft.getTextureManager().release(old);
		}
		OVERRIDES.clear();
		BUILTIN.clear();

		for (Kind kind : Kind.values()) {
			Path file = DIR.resolve(kind.file);
			if (Files.isRegularFile(file)) {
				try (InputStream in = Files.newInputStream(file)) {
					NativeImage image = NativeImage.read(in);
					Identifier id = Identifier.fromNamespaceAndPath(
						"yamusic", "custom_icon/" + kind.name().toLowerCase(Locale.ROOT)
					);
					DynamicTexture texture = new DynamicTexture(() -> "yamusic " + kind.file, image);
					minecraft.getTextureManager().register(id, texture);
					OVERRIDES.put(kind, id);
					continue;
				} catch (Exception e) {
					LOG.warn("Failed to load override icon {}", file.getFileName(), e);
				}
			}
			if (resourceExists(minecraft, kind.builtin)) {
				BUILTIN.add(kind);
			}
		}
		ready = true;
		LOG.info("Icons: overrides={}, builtin={}", OVERRIDES.keySet(), BUILTIN);
	}

	private static boolean resourceExists(Minecraft minecraft, Identifier id) {
		try {
			return minecraft.getResourceManager().getResource(id).isPresent();
		} catch (Exception e) {
			return false;
		}
	}

	static boolean draw(GuiGraphicsExtractor g, Kind kind, int x, int y, int size, int color) {
		if (!ready) {
			reload(Minecraft.getInstance());
		}
		Kind key = kind;
		if (kind == Kind.HEART_ON && !has(Kind.HEART_ON) && has(Kind.HEART)) {
			key = Kind.HEART;
		}
		if (kind == Kind.EYE_OFF && !has(Kind.EYE_OFF) && has(Kind.EYE)) {
			key = Kind.EYE;
		}
		Identifier override = OVERRIDES.get(key);
		if (override != null) {
			g.blit(RenderPipelines.GUI_TEXTURED, override, x, y, 0.0f, 0.0f, size, size, size, size, color);
			return true;
		}
		if (BUILTIN.contains(key)) {
			g.blit(RenderPipelines.GUI_TEXTURED, key.builtin, x, y, 0.0f, 0.0f, size, size, size, size, color);
			return true;
		}
		return false;
	}

	private static boolean has(Kind kind) {
		return OVERRIDES.containsKey(kind) || BUILTIN.contains(kind);
	}
}
