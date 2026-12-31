package dev.yamusic;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

final class CoverTexture {
    private static final Identifier ID = Identifier.fromNamespaceAndPath((String)"yamusic", (String)"cover");
    private static CoverArt current;
    private static CoverArt failed;

    CoverTexture() {
    }

    static void update(Minecraft minecraft, CoverArt coverArt) {
        if (coverArt == current || coverArt != null && coverArt == failed) {
            return;
        }
        if (coverArt == null) {
            minecraft.getTextureManager().release(ID);
            current = null;
            return;
        }
        int n = 128;
        NativeImage nativeImage = new NativeImage(n, n, false);
        DynamicTexture dynamicTexture = null;
        try {
            for (int i = 0; i < n; ++i) {
                for (int j = 0; j < n; ++j) {
                    nativeImage.setPixel(j, i, coverArt.pixel(j, i));
                }
            }
            dynamicTexture = new DynamicTexture(() -> "YaMusic cover", nativeImage);
            minecraft.getTextureManager().register(ID, (AbstractTexture)dynamicTexture);
            current = coverArt;
            failed = null;
        }
        catch (RuntimeException runtimeException) {
            if (dynamicTexture != null) {
                dynamicTexture.close();
            } else {
                nativeImage.close();
            }
            failed = coverArt;
        }
    }

    static boolean draw(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, int n3, CoverArt coverArt) {
        return draw(guiGraphicsExtractor, n, n2, n3, coverArt, 1f);
    }

    static boolean draw(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, int n3, CoverArt coverArt, float alpha) {
        if (coverArt == null || coverArt != current) {
            return false;
        }
        int a = Math.clamp(Math.round(255f * alpha), 0, 255);
        int tint = (a << 24) | 0x00FFFFFF;
        guiGraphicsExtractor.blit(RenderPipelines.GUI_TEXTURED, ID, n, n2, 0.0f, 0.0f, n3, n3, n3, n3, tint);
        return true;
    }
}

