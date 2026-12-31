package dev.yamusic;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Icons: baked into the jar at {@code assets/yamusic/textures/icons/*.png},
 * optionally overridden by {@code config/yamusic/icons/*.png}.
 * <p>
 * Always uploaded as {@link DynamicTexture} so a bad zip entry cannot leave a
 * missing-texture (magenta) slot — failed loads fall through to vector icons.
 */
final class IconPack {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");
	private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("yamusic").resolve("icons");
	private static final Map<Kind, Identifier> LOADED = new EnumMap<>(Kind.class);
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

					prev.png / play.png / pause.png / next.png / shuffle.png
					heart.png / heart_on.png / cross.png
					eye.png / eye_off.png / speaker.png / logout.png

					После замены — переоткрой плеер.
					""".replace("\n", System.lineSeparator()));
			}
		} catch (IOException e) {
			LOG.warn("Cannot create icon folder {}", DIR, e);
		}
	}

	static synchronized void reload(Minecraft minecraft) {
		ensureFolder();
		for (Identifier old : LOADED.values()) {
			minecraft.getTextureManager().release(old);
		}
		LOADED.clear();

		for (Kind kind : Kind.values()) {
			Identifier id = Identifier.fromNamespaceAndPath(
				"yamusic", "icon_dyn/" + kind.name().toLowerCase(Locale.ROOT)
			);
			NativeImage image = null;
			Path override = DIR.resolve(kind.file);
			if (Files.isRegularFile(override)) {
				try (InputStream in = Files.newInputStream(override)) {
					image = NativeImage.read(in);
				} catch (Exception e) {
					LOG.warn("Bad override icon {}", override.getFileName(), e);
				}
			}
			if (image == null) {
				image = readBuiltin(minecraft, kind);
			}
			if (image == null) {
				continue;
			}
			try {
				DynamicTexture texture = new DynamicTexture(() -> "yamusic " + kind.file, image);
				minecraft.getTextureManager().register(id, texture);
				LOADED.put(kind, id);
			} catch (Exception e) {
				image.close();
				LOG.warn("Failed to register icon {}", kind.file, e);
			}
		}
		ready = true;
		LOG.info("Icons loaded: {}", LOADED.keySet());
	}

	private static NativeImage readBuiltin(Minecraft minecraft, Kind kind) {
		try {
			Optional<Resource> res = minecraft.getResourceManager().getResource(kind.builtin);
			if (res.isEmpty()) {
				return null;
			}
			try (InputStream in = res.get().open()) {
				return NativeImage.read(in);
			}
		} catch (Exception e) {
			LOG.warn("Builtin icon {} unreadable — vector fallback ({})", kind.file, e.toString());
			return null;
		}
	}

	static boolean draw(GuiGraphicsExtractor g, Kind kind, int x, int y, int size, int color) {
		if (!ready) {
			reload(Minecraft.getInstance());
		}
		Kind key = kind;
		if (kind == Kind.HEART_ON && !LOADED.containsKey(Kind.HEART_ON) && LOADED.containsKey(Kind.HEART)) {
			key = Kind.HEART;
		}
		if (kind == Kind.EYE_OFF && !LOADED.containsKey(Kind.EYE_OFF) && LOADED.containsKey(Kind.EYE)) {
			key = Kind.EYE;
		}
		Identifier id = LOADED.get(key);
		if (id == null) {
			return false;
		}
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0.0f, 0.0f, size, size, size, size, color);
		return true;
	}
}
