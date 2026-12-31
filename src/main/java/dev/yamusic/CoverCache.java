package dev.yamusic;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** Small multi-cover texture cache for search results / lists. */
final class CoverCache {
	private static final int MAX = 32;
	private static final Map<String, Slot> SLOTS = new LinkedHashMap<>(32, 0.75f, true);
	private static final Set<String> LOADING = ConcurrentHashMap.newKeySet();

	private CoverCache() {
	}

	static void request(String key, String coverUrl) {
		if (key == null || key.isBlank() || coverUrl == null || coverUrl.isBlank()) {
			return;
		}
		synchronized (SLOTS) {
			if (SLOTS.containsKey(key)) {
				return;
			}
		}
		if (!LOADING.add(key)) {
			return;
		}
		String thumb = coverUrl.replace("400x400", "100x100").replace("%%", "100x100");
		Thread.ofVirtual().name("YaMusic cover").start(() -> {
			try {
				byte[] bytes = YaMusic.PLAYER.fetchCover(thumb);
				if (bytes == null || bytes.length == 0) {
					return;
				}
				CoverArt art = CoverArt.decode(bytes);
				if (art == null) {
					return;
				}
				Minecraft mc = Minecraft.getInstance();
				if (mc != null) {
					mc.execute(() -> upload(mc, key, art));
				}
			} catch (Exception ignored) {
			} finally {
				LOADING.remove(key);
			}
		});
	}

	private static void upload(Minecraft mc, String key, CoverArt art) {
		synchronized (SLOTS) {
			if (SLOTS.containsKey(key)) {
				return;
			}
			while (SLOTS.size() >= MAX) {
				Iterator<Map.Entry<String, Slot>> it = SLOTS.entrySet().iterator();
				if (!it.hasNext()) {
					break;
				}
				Map.Entry<String, Slot> oldest = it.next();
				it.remove();
				release(mc, oldest.getValue());
			}
			Identifier id = Identifier.fromNamespaceAndPath("yamusic", "cover_cache/" + sanitize(key));
			int n = CoverArt.SIZE;
			NativeImage image = new NativeImage(n, n, false);
			DynamicTexture tex = null;
			try {
				for (int y = 0; y < n; y++) {
					for (int x = 0; x < n; x++) {
						image.setPixel(x, y, art.pixel(x, y));
					}
				}
				tex = new DynamicTexture(() -> "YaMusic cover " + key, image);
				mc.getTextureManager().register(id, (AbstractTexture) tex);
				SLOTS.put(key, new Slot(id, art, tex));
			} catch (RuntimeException e) {
				if (tex != null) {
					tex.close();
				} else {
					image.close();
				}
			}
		}
	}

	static boolean draw(GuiGraphicsExtractor g, int x, int y, int size, String key, float alpha) {
		Slot slot;
		synchronized (SLOTS) {
			slot = key == null ? null : SLOTS.get(key);
		}
		if (slot == null) {
			return false;
		}
		int a = Math.clamp(Math.round(255f * alpha), 0, 255);
		int tint = (a << 24) | 0x00FFFFFF;
		g.blit(RenderPipelines.GUI_TEXTURED, slot.id, x, y, 0.0f, 0.0f, size, size, size, size, tint);
		return true;
	}

	static void clear(Minecraft mc) {
		synchronized (SLOTS) {
			for (Slot slot : SLOTS.values()) {
				release(mc, slot);
			}
			SLOTS.clear();
		}
		LOADING.clear();
	}

	private static void release(Minecraft mc, Slot slot) {
		try {
			mc.getTextureManager().release(slot.id);
		} catch (Exception ignored) {
		}
		try {
			slot.tex.close();
		} catch (Exception ignored) {
		}
	}

	private static String sanitize(String key) {
		StringBuilder sb = new StringBuilder(key.length());
		for (int i = 0; i < key.length(); i++) {
			char c = key.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
				sb.append(c);
			} else {
				sb.append('_');
			}
		}
		return sb.toString();
	}

	private record Slot(Identifier id, CoverArt art, DynamicTexture tex) {
	}
}
