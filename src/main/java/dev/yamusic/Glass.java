package dev.yamusic;

import dev.yamusic.CoverArt;
import dev.yamusic.CoverTexture;
import dev.yamusic.Palette;
import dev.yamusic.Player;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class Glass {
    private static final Map<String, Identifier> MASKS = new HashMap<String, Identifier>();
    private static Palette from = Palette.DEFAULT;
    private static Palette target = Palette.DEFAULT;
    private static long changed;

    Glass() {
    }

    static Palette sample(Player.State state) {
        Palette palette;
        long l = System.nanoTime();
        Palette palette2 = from.blend(target, (double)(l - changed) / 4.8E8);
        Palette palette3 = palette = state.art() == null ? Palette.DEFAULT : state.art().palette;
        if (state.status() != Player.Status.LOADING && !palette.equals(target)) {
            from = changed == 0L ? palette : palette2;
            target = palette;
            changed = l;
            return from;
        }
        return palette2;
    }

    static int alpha(int n, int n2) {
        return n & 0xFFFFFF | n2 << 24;
    }

    static void layer(GuiGraphicsExtractor guiGraphicsExtractor, String string2, int n, int n2, int n3, int n4, int n5) {
        if (n3 <= 0 || n4 <= 0) {
            return;
        }
        Identifier identifier = MASKS.computeIfAbsent(string2, string -> Identifier.fromNamespaceAndPath((String)"yamusic", (String)("textures/glass/" + string + ".png")));
        guiGraphicsExtractor.blit(RenderPipelines.GUI_TEXTURED, identifier, n, n2, 0.0f, 0.0f, n3, n4, n3, n4, n5);
    }

    static void surface(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, Palette palette, boolean bl, int n3) {
        int n4 = bl ? 172 : 278;
        int n5 = bl ? 48 : 204;
        int n6 = bl ? 7 : 13;
        String string = bl ? "widget_" : "panel_";
        Glass.layer(guiGraphicsExtractor, string + "shade", n - n6, n2 - n6, n4 + 2 * n6, n5 + 2 * n6, -1342177280);
        Glass.layer(guiGraphicsExtractor, string + "base", n, n2, n4, n5, Glass.alpha(Palette.mix(-16381931, palette.primary(), 0.11), bl ? 191 : 156));
        Glass.layer(guiGraphicsExtractor, string + "tint", n, n2, n4, n5, Glass.alpha(palette.primary(), bl ? 125 : 154));
        Glass.layer(guiGraphicsExtractor, string + "wash", n, n2, n4, n5, Glass.alpha(palette.secondary(), bl ? 135 : 166));
        Glass.layer(guiGraphicsExtractor, string + "shine", n, n2, n4, n5, -167772161);
        if (!bl) {
            int n7 = Math.clamp((long)(n3 - n), 0, n4);
            Glass.layer(guiGraphicsExtractor, "glint", n + 17 + n7 * (n4 - 120) / n4, n2, 86, 5, -536870913);
        }
    }

    static void pill(GuiGraphicsExtractor guiGraphicsExtractor, String string, int n, int n2, int n3, int n4, int n5, int n6) {
        Glass.layer(guiGraphicsExtractor, string, n, n2, n3, n4, n5);
        Glass.layer(guiGraphicsExtractor, string + "_rim", n, n2, n3, n4, Glass.alpha(0xFFFFFF, n6));
    }

    static void circle(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, int n3, int n4, int n5) {
        Glass.pill(guiGraphicsExtractor, "round", n, n2, n3, n3, n4, n5);
    }

    static void art(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, int n3, CoverArt coverArt, Palette palette) {
        Glass.layer(guiGraphicsExtractor, "art", n, n2 + 2, n3, n3, 0x50000000);
        Glass.layer(guiGraphicsExtractor, "art", n, n2, n3, n3, -1341058791);
        if (!CoverTexture.draw(guiGraphicsExtractor, n, n2, n3, coverArt)) {
            int n4 = n3 / 4;
            Glass.layer(guiGraphicsExtractor, "note", n + n4, n2 + n4, n3 - 2 * n4, n3 - 2 * n4, palette.highlight());
        }
        Glass.layer(guiGraphicsExtractor, "art_rim", n, n2, n3, n3, -1761607681);
    }
}

