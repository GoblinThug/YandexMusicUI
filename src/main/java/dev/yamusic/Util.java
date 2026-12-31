package dev.yamusic;

import java.awt.Desktop;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Util {
	private static final Logger LOG = LoggerFactory.getLogger("YaMusic");

	private Util() {
	}

	static void openUrl(String url) {
		try {
			if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
				Desktop.getDesktop().browse(URI.create(url));
				return;
			}
		} catch (Exception e) {
			LOG.debug("Desktop browse failed", e);
		}
		try {
			String os = System.getProperty("os.name", "").toLowerCase();
			if (os.contains("win")) {
				new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
			} else if (os.contains("mac")) {
				new ProcessBuilder("open", url).start();
			} else {
				new ProcessBuilder("xdg-open", url).start();
			}
		} catch (Exception e) {
			LOG.warn("Cannot open URL {}", url, e);
		}
	}

	/** Copy to system clipboard; prefers Minecraft's clipboard (works off the AWT EDT). */
	static void copyText(String text) {
		if (text == null || text.isEmpty()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			mc.execute(() -> {
				try {
					mc.keyboardHandler.setClipboard(text);
				} catch (Exception e) {
					LOG.debug("MC clipboard failed", e);
					awtCopy(text);
				}
			});
			return;
		}
		awtCopy(text);
	}

	private static void awtCopy(String text) {
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
		} catch (Exception e) {
			LOG.debug("AWT clipboard failed", e);
		}
	}
}
