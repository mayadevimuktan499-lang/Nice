src/main/java/client/StarterClient.java
  package client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public class StarterClient implements ClientModInitializer {
    enum Mod { PLAYER_ESP, BLOCK_ESP, SUS_CHUNKS, BASE_FINDER, FLIGHT, AIM_ASSIST;
        boolean on; KeyMapping key; }

    static final int SCAN_RADIUS = 4;      // chunks
    static final int SUS_THRESHOLD = 6;    // containers etc. per chunk
    static final float AIM_STRENGTH = 0.15f;

    final List<BlockPos> blocks = new ArrayList<>();
    final List<ChunkPos> sus = new ArrayList<>();
    final Set<ChunkPos> reported = new HashSet<>();
    Object lastLevel;
    int ticks;

    static boolean wanted(BlockState s) {   // edit this list for Block ESP
        return s.is(Blocks.ANCIENT_DEBRIS) || s.is(Blocks.DIAMOND_ORE)
            || s.is(Blocks.DEEPSLATE_DIAMOND_ORE) || s.is(Blocks.SPAWNER);
    }

    @Override
    public void onInitializeClient() {
        var cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("starterclient", "main"));
        KeyMapping menu = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "Open menu", InputConstants.Type.KEYSYM, InputConstants.KEY_RSHIFT, cat));
        for (Mod m : Mod.values())   // unbound: set them in Options > Controls
            m.key = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Toggle " + m.name(), InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), cat));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menu.consumeClick()) mc.setScreen(new Menu());
            for (Mod m : Mod.values()) while (m.key.consumeClick()) toggle(m);
            if (mc.player == null || mc.level == null) return;
            if (mc.level != lastLevel) { lastLevel = mc.level; blocks.clear(); sus.clear(); reported.clear(); }
            if (Mod.FLIGHT.on) mc.player.getAbilities().mayfly = true;
            if (++ticks % 40 == 0) scan(mc);
            if (Mod.AIM_ASSIST.on && mc.screen == null && mc.options.keyAttack.isDown()) aim(mc);
        });

        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(ctx -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            if (Mod.PLAYER_ESP.on)
                for (Player p : mc.level.players())
                    if (p != mc.player) box(p.getBoundingBox(), 0xFFFF3333);
            if (Mod.BLOCK_ESP.on)
                for (BlockPos p : blocks) box(new AABB(p), 0xFF33FFFF);
            if (Mod.SUS_CHUNKS.on)
                for (ChunkPos c : sus)
                    box(new AABB(c.getMinBlockX(), 63, c.getMinBlockZ(),
                                 c.getMaxBlockX() + 1, 63.2, c.getMaxBlockZ() + 1), 0xFFFFAA00);
        });
    }

    static void box(AABB b, int color) {
        Gizmos.cuboid(b, GizmoStyle.stroke(color)).setAlwaysOnTop();
    }

    void toggle(Mod m) {
        m.on = !m.on;
        var p = Minecraft.getInstance().player;
        if (m == Mod.FLIGHT && !m.on && p != null && !p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = false;
            p.getAbilities().flying = false;
        }
    }

    void scan(Minecraft mc) {
        blocks.clear();
        sus.clear();
        if (!Mod.BLOCK_ESP.on && !Mod.SUS_CHUNKS.on && !Mod.BASE_FINDER.on) return;
        ChunkPos center = mc.player.chunkPosition();
        for (int cx = center.x - SCAN_RADIUS; cx <= center.x + SCAN_RADIUS; cx++)
        for (int cz = center.z - SCAN_RADIUS; cz <= center.z + SCAN_RADIUS; cz++) {
            var chunk = mc.level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) continue;
            int score = 0;
            for (BlockEntity be : chunk.getBlockEntities().values())
                if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity
                    || be instanceof ShulkerBoxBlockEntity || be instanceof HopperBlockEntity
                    || be instanceof AbstractFurnaceBlockEntity) score++;
            ChunkPos pos = chunk.getPos();
            if (score >= SUS_THRESHOLD) {
                sus.add(pos);
                if (Mod.BASE_FINDER.on && reported.add(pos))
                    mc.player.displayClientMessage(Component.literal("Possible base near X "
                        + pos.getMiddleBlockX() + " Z " + pos.getMiddleBlockZ()), false);
            }
            if (!Mod.BLOCK_ESP.on) continue;
            var sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                if (!sections[i].maybeHas(StarterClient::wanted)) continue;
                int baseY = chunk.getSectionYFromSectionIndex(i) * 16;
                for (int x = 0; x < 16; x++)
                for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    if (blocks.size() < 500 && wanted(sections[i].getBlockState(x, y, z)))
                        blocks.add(new BlockPos(pos.getMinBlockX() + x, baseY + y, pos.getMinBlockZ() + z));
            }
        }
    }

    void aim(Minecraft mc) {   // eases toward the closest visible player while you hold attack
        Player target = null;
        for (Player p : mc.level.players())
            if (p != mc.player && p.isAlive() && !p.isSpectator() && mc.player.distanceTo(p) < 4.5f
                && mc.player.hasLineOfSight(p)
                && (target == null || mc.player.distanceTo(p) < mc.player.distanceTo(target))) target = p;
        if (target == null) return;
        float yaw = mc.player.getYRot(), pitch = mc.player.getXRot();
        mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
        float dy = net.minecraft.util.Mth.wrapDegrees(mc.player.getYRot() - yaw);
        float dp = mc.player.getXRot() - pitch;
        mc.player.setYRot(yaw + dy * AIM_STRENGTH);
        mc.player.setXRot(pitch + dp * AIM_STRENGTH);
    }

    class Menu extends Screen {
        Menu() { super(Component.literal("Starter Client")); }

        @Override
        protected void init() {
            int y = height / 2 - 72;
            for (Mod m : Mod.values()) {
                addRenderableWidget(Button.builder(label(m), b -> { toggle(m); b.setMessage(label(m)); })
                    .bounds(width / 2 - 80, y, 160, 20).build());
                y += 24;
            }
        }

        Component label(Mod m) { return Component.literal(m.name() + (m.on ? ": ON" : ": OFF")); }

        @Override
        public boolean isPauseScreen() { return false; }
    }
}
