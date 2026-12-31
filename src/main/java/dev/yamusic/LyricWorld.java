package dev.yamusic;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;

/**
 * In-world lyrics: spawn at a fixed world point (not glued to the crosshair),
 * push out of solids like LyricsPlus keepOutOfBlocks, always face the player.
 */
final class LyricWorld {
	private static final int FULL_BRIGHT = 0xF000F0;
	private static final long ENTER_MS = 420L;
	private static final long LEAVE_MS = 650L;
	private static final int WRAP = 28;
	/** World-space gap between wrapped lines — must match {@link #drawInst}. */
	private static final double LINE_GAP = 0.34;

	private static Inst cur;
	private static Inst old;
	private static String trackKey = "";
	private static int lastIdx = -2;
	private static int spawnNo;
	private static boolean logged;

	private LyricWorld() {
	}

	static void register() {
		LevelRenderEvents.COLLECT_SUBMITS.register(LyricWorld::render);
	}

	static void clear() {
		cur = null;
		old = null;
		trackKey = "";
		lastIdx = -2;
	}

	private static void render(LevelRenderContext context) {
		try {
			if (!LyricSettings.worldEnabled) {
				return;
			}
			Minecraft mc = Minecraft.getInstance();
			ClientLevel level = mc.level;
			if (level == null || mc.player == null) {
				return;
			}
			if (context.levelState() == null || context.levelState().cameraRenderState == null) {
				return;
			}
			var cam = context.levelState().cameraRenderState;
			var collector = context.submitNodeCollector();
			var pose = context.poseStack();
			if (cam.pos == null || cam.orientation == null || collector == null || pose == null) {
				return;
			}

			Player.State state = YaMusic.PLAYER.state();
			SyncedLyrics lyrics = LyricOverlay.lyrics();
			if (!state.ready() || lyrics == null || lyrics.empty()) {
				cur = null;
				old = null;
				lastIdx = -2;
				return;
			}

			String key = state.title() + '\0' + state.artist() + '\0' + state.duration();
			if (!key.equals(trackKey)) {
				trackKey = key;
				cur = null;
				old = null;
				lastIdx = -2;
			}

			double cx = cam.pos.x;
			double cy = cam.pos.y;
			double cz = cam.pos.z;
			float qx = cam.orientation.x;
			float qy = cam.orientation.y;
			float qz = cam.orientation.z;
			float qw = cam.orientation.w;
			double lx = -2.0 * (qx * qz + qw * qy);
			double ly = -2.0 * (qy * qz - qw * qx);
			double lz = -(1.0 - 2.0 * (qx * qx + qy * qy));

			long now = System.currentTimeMillis();
			int idx = lyrics.lineAt(state.elapsed());
			if (idx != lastIdx) {
				lastIdx = idx;
				if (cur != null) {
					cur.leftAt = now;
					old = cur;
					cur = null;
				}
				if (idx >= 0) {
					String text = lyrics.lines.get(idx).text();
					if (text != null && !text.isBlank()) {
						long hold = 3500L;
						if (idx + 1 < lyrics.lines.size()) {
							hold = Math.max(800L, lyrics.lines.get(idx + 1).startMs() - lyrics.lines.get(idx).startMs());
						}
						cur = spawn(level, text.strip(), cx, cy, cz, lx, ly, lz, now, hold);
					}
				}
			}

			if (old != null && now - old.leftAt > LEAVE_MS) {
				old = null;
			}

			// Face the camera every frame (same as LyricsPlus) so glyphs stay readable
			// and aren't culled when the player turns.
			Quaternionf faceCam = new Quaternionf(
				cam.orientation.x, cam.orientation.y, cam.orientation.z, cam.orientation.w
			);
			Font font = mc.font;
			int drawn = 0;
			if (old != null) {
				drawn += drawInst(old, cx, cy, cz, now, state, font, pose, collector, faceCam);
			}
			if (cur != null) {
				drawn += drawInst(cur, cx, cy, cz, now, state, font, pose, collector, faceCam);
			}
			if (!logged && drawn > 0) {
				logged = true;
				System.out.println("[YaMusic] 3D lyrics: first frame (" + drawn + " submit(s))");
			}
		} catch (Throwable t) {
			System.err.println("[YaMusic] 3D lyrics error: " + t);
			t.printStackTrace();
		}
	}

	/**
	 * CENTER placement: pin in world space where spawned (does not follow the crosshair).
	 * Side offset alternates like LyricsPlus SCATTER so lines don't stack on one point.
	 */
	private static Inst spawn(
		ClientLevel level,
		String text,
		double cx, double cy, double cz,
		double lx, double ly, double lz,
		long now,
		long holdMs
	) {
		Inst inst = new Inst();
		inst.text = text;
		inst.lines = wrap(text, WRAP);
		inst.born = now;
		inst.dur = holdMs;
		inst.number = ++spawnNo;

		double horiz = Math.sqrt(lx * lx + lz * lz);
		double rightX = horiz > 1.0E-4 ? lz / horiz : 1.0;
		double rightZ = horiz > 1.0E-4 ? -lx / horiz : 0.0;

		double distance = LyricSettings.worldDistance;
		double side = (inst.number % 2 == 1 ? -1 : 1) * 3.2 * (distance / 18.0);
		double up = inst.number % 3 == 0 ? 1.6 : (inst.number % 2 == 1 ? 0.7 : 1.2);

		inst.x = cx + lx * distance + rightX * side;
		inst.y = cy + ly * distance + up;
		inst.z = cz + lz * distance + rightZ * side;
		keepOutOfBlocks(level, inst, cx, cy, cz);
		return inst;
	}

	/**
	 * Clear solids using the full multi-line box, aligned so the bottom of the text
	 * sits above blocks. Obstacle pull only checks the sight-line at text height —
	 * never the ground under the glyph box (that was yanking multi-line text into the face).
	 */
	private static void keepOutOfBlocks(ClientLevel level, Inst inst, double cx, double cy, double cz) {
		double dx = inst.x - cx;
		double dy = inst.y - cy;
		double dz = inst.z - cz;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (dist < 1.0E-4) {
			return;
		}

		Box box = measure(inst, dist);
		double sideX = -dz;
		double sideZ = dx;
		double sideLen = Math.sqrt(sideX * sideX + sideZ * sideZ);
		if (sideLen > 1.0E-4) {
			sideX /= sideLen;
			sideZ /= sideLen;
		} else {
			sideX = 1.0;
			sideZ = 0.0;
		}

		liftAboveGround(level, inst, box, sideX, sideZ);

		// Pull closer only when a solid blocks the line of sight at the text baseline
		// (not at baseline-below, which is usually the floor).
		dx = inst.x - cx;
		dy = inst.y - cy;
		dz = inst.z - cz;
		dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double inv = 1.0 / Math.max(1.0E-4, dist);
		double clear = dist;
		double minClear = Math.min(dist, Math.max(6.0, LyricSettings.worldDistance * 0.35));
		for (double t = 1.0; t < dist - 0.4; t += 0.5) {
			double px = cx + dx * inv * t;
			double py = cy + dy * inv * t;
			double pz = cz + dz * inv * t;
			if (solid(level, px, py, pz)) {
				clear = Math.max(minClear, t - 1.0);
				break;
			}
		}
		if (clear < dist - 0.05) {
			inst.x = cx + dx * inv * clear;
			inst.y = cy + dy * inv * clear;
			inst.z = cz + dz * inv * clear;
			box = measure(inst, clear);
			liftAboveGround(level, inst, box, sideX, sideZ);
		}
	}

	/** Raise so the bottom of the (possibly multi-line) text clears solids under it. */
	private static void liftAboveGround(ClientLevel level, Inst inst, Box box, double sideX, double sideZ) {
		double y = inst.y;
		for (int iter = 0; iter < 14; iter++) {
			double hitTop = Double.NaN;
			for (int j = -1; j <= 1; j++) {
				double sx = inst.x + sideX * box.halfW * j * 0.95;
				double sz = inst.z + sideZ * box.halfW * j * 0.95;
				for (int k = 0; k <= 4; k++) {
					double t = k / 4.0;
					double sy = y - box.below + t * (box.below + box.above);
					if (!solid(level, sx, sy, sz)) {
						continue;
					}
					hitTop = Double.isNaN(hitTop) ? Math.floor(sy) : Math.max(hitTop, Math.floor(sy));
				}
			}
			if (Double.isNaN(hitTop)) {
				inst.y = y;
				return;
			}
			y = hitTop + 1.0 + box.below + 0.2;
			if (y - inst.y > 10.0) {
				inst.y = y;
				return;
			}
			inst.y = y;
		}
	}

	private static Box measure(Inst inst, double dist) {
		float size = sizeAt(dist, inst.text.length());
		float lineScale = inst.lines.length > 1 ? size * 0.92f : size;
		double glyph = 9.0 * 0.025 * lineScale;
		// Matches drawInst local lineStep (12px) after 0.025*lineScale.
		double lineWorld = 12.0 * 0.025 * lineScale;
		double below = (inst.lines.length - 1) * lineWorld + glyph * 0.9;
		double above = glyph * 0.35;
		int maxChars = 1;
		for (String line : inst.lines) {
			maxChars = Math.max(maxChars, line.length());
		}
		double halfW = Math.max(12, maxChars) * 6.0 * 0.025 * lineScale / 2.0;
		return new Box(halfW, below, above, size, lineScale);
	}

	private static boolean solid(ClientLevel level, double x, double y, double z) {
		BlockPos pos = BlockPos.containing(x, y, z);
		BlockState state = level.getBlockState(pos);
		if (state.isAir()) {
			return false;
		}
		var shape = state.getCollisionShape(level, pos);
		return shape != Shapes.empty() && !shape.isEmpty();
	}

	private static int drawInst(
		Inst inst,
		double cx, double cy, double cz,
		long now,
		Player.State state,
		Font font,
		com.mojang.blaze3d.vertex.PoseStack pose,
		net.minecraft.client.renderer.SubmitNodeCollector collector,
		Quaternionf faceCam
	) {
		boolean leaving = inst.leftAt != 0L;
		double dx = inst.x - cx;
		double dy = inst.y - cy;
		double dz = inst.z - cz;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (dist > 140.0) {
			return 0;
		}

		long age = now - inst.born;
		float size = sizeAt(dist, inst.text.length());
		float alpha = 1f;
		float scaleMul = 1f;
		double yOff = 0.0;

		if (leaving) {
			float t = Math.min(1f, (now - inst.leftAt) / (float) LEAVE_MS);
			alpha = 1f - smoothstep((t - 0.08f) / 0.92f);
			scaleMul = 1f - 0.14f * smoothstep(t);
			yOff = easeOut(t) * 0.16 * size;
		} else if (age < ENTER_MS) {
			float t = age / (float) ENTER_MS;
			scaleMul = 0.55f + 0.45f * easeOutBack(t, 1.70158f);
			alpha = Math.min(1f, age / 110f);
			yOff = -(1.0 - easeOut(t)) * 0.12 * size;
		}

		if (alpha <= 0.02f || size * scaleMul < 0.05f) {
			return 0;
		}

		float scale = size * scaleMul;
		int argb = withAlpha(colorRgb(state), alpha);
		Matrix4f billboard = new Matrix4f().rotation((Quaternionfc) faceCam);

		String[] lines = inst.lines != null ? inst.lines : wrap(inst.text, WRAP);
		float lineScale = lines.length > 1 ? scale * 0.92f : scale;
		// Stack wrapped lines in billboard-local space so the whole block keeps facing the player.
		float lineStep = 12f;

		pose.pushPose();
		pose.translate(dx, dy + yOff, dz);
		pose.mulPose((Matrix4fc) billboard);
		pose.scale(0.025f * lineScale, -0.025f * lineScale, 0.025f * lineScale);
		Matrix4f frozen = new Matrix4f((Matrix4fc) pose.last().pose());
		pose.popPose();

		// Glyph layers must sit on different depths — same-plane outline/shadow Z-fights
		// and looks like the text is flickering / jittering.
		final float zShadow = -0.06f;
		final float zOutline = -0.03f;
		final float zMain = 0.02f;

		int submits = 0;
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i];
			int tw = font.width(line);
			FormattedCharSequence seq = Component.literal(line).getVisualOrderText();
			pose.pushPose();
			pose.last().pose().set(frozen);
			float baseX = -tw * 0.5f;
			float baseY = i * lineStep;
			Matrix4f lineBase = new Matrix4f((Matrix4fc) pose.last().pose());
			if (LyricSettings.textShadow) {
				float o = LyricSettings.shadowOffset;
				int shadow = withAlpha(0x000000, alpha * LyricSettings.shadowOpacity);
				pose.last().pose().set(lineBase);
				pose.translate(0.0f, 0.0f, zShadow);
				collector.submitText(
					pose, baseX + o, baseY + o, seq, false,
					Font.DisplayMode.SEE_THROUGH, FULL_BRIGHT, shadow, 0, 0
				);
			}
			if (LyricSettings.textOutline) {
				int outline = withAlpha(0x000000, alpha * LyricSettings.outlineOpacity);
				int t = LyricSettings.outlineThickness;
				pose.last().pose().set(lineBase);
				pose.translate(0.0f, 0.0f, zOutline);
				for (int ox = -t; ox <= t; ox++) {
					for (int oy = -t; oy <= t; oy++) {
						if (ox == 0 && oy == 0) {
							continue;
						}
						collector.submitText(
							pose, baseX + ox, baseY + oy, seq, false,
							Font.DisplayMode.SEE_THROUGH, FULL_BRIGHT, outline, 0, 0
						);
					}
				}
			}
			pose.last().pose().set(lineBase);
			pose.translate(0.0f, 0.0f, zMain);
			collector.submitText(
				pose, baseX, baseY, seq, false,
				Font.DisplayMode.SEE_THROUGH, FULL_BRIGHT, argb, 0, 0
			);
			pose.popPose();
			submits++;
		}
		return submits;
	}

	private static float sizeAt(double dist, int chars) {
		float f = (float) Math.pow(Math.max(4.0, dist) / 4.0, 0.85);
		return (chars <= 10 ? 2.5f : 1.9f) * f * LyricSettings.worldScale;
	}

	private static int colorRgb(Player.State state) {
		return LyricSettings.colorRgb(state);
	}

	private static int withAlpha(int rgb, float a) {
		int alpha = Math.max(8, Math.min(255, Math.round(255f * a)));
		return (alpha << 24) | (rgb & 0xFFFFFF);
	}

	private static float smoothstep(float t) {
		t = Math.clamp(t, 0f, 1f);
		return t * t * (3f - 2f * t);
	}

	private static float easeOut(float t) {
		t = Math.clamp(t, 0f, 1f);
		float u = 1f - t;
		return 1f - u * u * u;
	}

	private static float easeOutBack(float t, float s) {
		t = Math.clamp(t, 0f, 1f);
		float c = s + 1f;
		float u = t - 1f;
		return 1f + c * u * u * u + s * u * u;
	}

	private static String[] wrap(String text, int soft) {
		if (text.length() <= soft) {
			return new String[]{text};
		}
		String[] words = text.split("\\s+");
		java.util.ArrayList<String> lines = new java.util.ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (String w : words) {
			if (cur.length() > 0 && cur.length() + 1 + w.length() > soft) {
				lines.add(cur.toString());
				cur.setLength(0);
			}
			if (cur.length() > 0) {
				cur.append(' ');
			}
			cur.append(w);
		}
		if (cur.length() > 0) {
			lines.add(cur.toString());
		}
		return lines.toArray(String[]::new);
	}

	private record Box(double halfW, double below, double above, float size, float lineScale) {}

	private static final class Inst {
		String text;
		String[] lines = new String[0];
		double x, y, z;
		int number;
		long born;
		long dur;
		long leftAt;
	}
}
