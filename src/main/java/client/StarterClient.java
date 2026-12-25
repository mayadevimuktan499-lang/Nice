package client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class StarterClient implements ClientModInitializer {
    enum Mod { PLAYER_ESP, BLOCK_ESP, SUS_CHUNKS, BASE_FINDER, FLIGHT, AIM_ASSIST, FREECAM;
        boolean on; KeyMapping key; }

    public static String fakeName = "";   // read by NameMixin

    int radius = 4, flySpeed = 1, ticks;
    final Set<Block> targets = new LinkedHashSet<>(List.of(
        Blocks.ANCIENT_DEBRIS, Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.SPAWNER));
    final List<BlockPos> blocks = new ArrayList<>();
    final List<ChunkPos> sus = new ArrayList<>();
    final Set<ChunkPos> reported = new HashSet<>();
    Object lastLevel;
    Marker cam;
    LocalPlayer camOwner;

    @Override
    public void onInitializeClient() {
        var cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("starterclient", "main"));
        KeyMapping menu = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "Open menu", InputConstants.Type.KEYSYM, InputConstants.KEY_RSHIFT, cat));
        for (Mod m : Mod.values())
            m.key = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Toggle " + m.name(), InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), cat));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menu.consumeClick()) mc.setScreen(new Menu());
            for (Mod m : Mod.values()) while (m.key.consumeClick()) toggle(m);
            if (mc.player == null || mc.level == null) return;
            if (mc.level != lastLevel) { lastLevel = mc.level; blocks.clear(); sus.clear(); reported.clear(); }
            if (Mod.FREECAM.on && mc.player != camOwner) toggle(Mod.FREECAM);   // died or changed world
            if (Mod.FLIGHT.on) {
                mc.player.getAbilities().mayfly = true;
                mc.player.getAbilities().setFlyingSpeed(0.05f * flySpeed);
            }
            if (Mod.FREECAM.on) moveCamera(mc);
            if (++ticks % 40 == 0) scan(mc);
            if (Mod.AIM_ASSIST.on && !Mod.FREECAM.on && mc.screen == null && mc.options.keyAttack.isDown()) aim(mc);
        });

        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(ctx -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            if (Mod.FREECAM.on && cam != null) {   // smooth looking around
                cam.setYRot(mc.player.getYRot()); cam.yRotO = mc.player.getYRot();
                cam.setXRot(mc.player.getXRot()); cam.xRotO = mc.player.getXRot();
            }
            if (Mod.PLAYER_ESP.on)
                for (Player p : mc.level.players())
                    if (p != mc.player) box(p.getBoundingBox(), 0xFFFF3333);
            if (Mod.BLOCK_ESP.on)
                for (BlockPos p : blocks)
                    box(new AABB(p), 0xFF000000 | mc.level.getBlockState(p).getBlock().defaultMapColor().col);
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
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        m.on = !m.on;
        var p = mc.player;
        if (m == Mod.FLIGHT && !m.on) {
            p.getAbilities().setFlyingSpeed(0.05f);
            if (!p.isCreative() && !p.isSpectator()) {
                p.getAbilities().mayfly = false;
                p.getAbilities().flying = false;
            }
        }
        if (m == Mod.FREECAM) {
            if (m.on) {
                camOwner = p;
                cam = new Marker(EntityType.MARKER, mc.level);
                cam.setPos(p.getEyePosition());
                cam.setOldPosAndRot();
                p.input = new ClientInput();   // body stands still
                mc.setCameraEntity(cam);
            } else {
                p.input = new KeyboardInput(mc.options);
                mc.setCameraEntity(p);
            }
        }
        if (m == Mod.BLOCK_ESP) scan(mc);
    }

    void moveCamera(Minecraft mc) {
        var o = mc.options;
        double f = (o.keyUp.isDown() ? 1 : 0) - (o.keyDown.isDown() ? 1 : 0);
        double s = (o.keyLeft.isDown() ? 1 : 0) - (o.keyRight.isDown() ? 1 : 0);
        double up = (o.keyJump.isDown() ? 1 : 0) - (o.keyShift.isDown() ? 1 : 0);
        double yaw = Math.toRadians(mc.player.getYRot()), speed = 0.4 * flySpeed;
        cam.setOldPosAndRot();
        cam.setPos(cam.position().add(new Vec3(
            -Math.sin(yaw) * f + Math.cos(yaw) * s, up, Math.cos(yaw) * f + Math.sin(yaw) * s).scale(speed)));
    }

    void scan(Minecraft mc) {
        blocks.clear();
        sus.clear();
        if (!Mod.BLOCK_ESP.on && !Mod.SUS_CHUNKS.on && !Mod.BASE_FINDER.on) return;
        ChunkPos center = mc.player.chunkPosition();
        for (int cx = center.x - radius; cx <= center.x + radius; cx++)
        for (int cz = center.z - radius; cz <= center.z + radius; cz++) {
            var chunk = mc.level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) continue;
            int score = 0;
            for (BlockEntity be : chunk.getBlockEntities().values())
                if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity
                    || be instanceof ShulkerBoxBlockEntity || be instanceof HopperBlockEntity
                    || be instanceof AbstractFurnaceBlockEntity) score++;
            ChunkPos pos = chunk.getPos();
            if (score >= 6) {
                sus.add(pos);
                if (Mod.BASE_FINDER.on && reported.add(pos))
                    mc.player.displayClientMessage(Component.literal("Possible base near X "
                        + pos.getMiddleBlockX() + " Z " + pos.getMiddleBlockZ()), false);
            }
            if (!Mod.BLOCK_ESP.on) continue;
            var sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                if (!sections[i].maybeHas((BlockState b) -> targets.contains(b.getBlock()))) continue;
                int baseY = chunk.getSectionYFromSectionIndex(i) * 16;
                for (int x = 0; x < 16; x++)
                for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    if (targets.contains(sections[i].getBlockState(x, y, z).getBlock()))
                        blocks.add(new BlockPos(pos.getMinBlockX() + x, baseY + y, pos.getMinBlockZ() + z));
            }
        }
        BlockPos me = mc.player.blockPosition();   // keep the nearest 500
        blocks.sort(Comparator.comparingDouble(b -> b.distSqr(me)));
        if (blocks.size() > 500) blocks.subList(500, blocks.size()).clear();
    }

    void aim(Minecraft mc) {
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
        mc.player.setYRot(yaw + dy * 0.15f);
        mc.player.setXRot(pitch + dp * 0.15f);
    }

    class Menu extends Screen {
        String status = "";
        int left, top;

        Menu() { super(Component.literal("Starter Client")); }

        @Override
        protected void init() {
            left = width / 2 - 155;
            top = Math.max(16, height / 2 - 100);
            int i = 0;
            for (Mod m : Mod.values()) {
                button(left + (i % 2) * 157, top + (i / 2) * 22, 153, label(m),
                    b -> { toggle(m); b.setMessage(Component.literal(label(m))); });
                i++;
            }
            int y = top + 92;
            button(left, y, 75, "Speed -", b -> { flySpeed = Math.max(1, flySpeed - 1); status = "Speed " + flySpeed; });
            button(left + 78, y, 75, "Speed +", b -> { flySpeed = Math.min(10, flySpeed + 1); status = "Speed " + flySpeed; });
            button(left + 157, y, 75, "Range -", b -> { radius = Math.max(1, radius - 1); status = "Range " + radius + " chunks"; });
            button(left + 235, y, 75, "Range +", b -> { radius = Math.min(8, radius + 1); status = "Range " + radius + " chunks"; });

            EditBox name = new EditBox(font, left, y + 24, 310, 20, Component.literal("Fake name"));
            name.setValue(fakeName);
            name.setHint(Component.literal("Fake name"));
            name.setResponder(s -> fakeName = s);
            addRenderableWidget(name);

            button(left, y + 48, 232, "All blocks list", b -> minecraft.setScreen(new BlockPicker(this, targets)));
            button(left + 235, y + 48, 75, "Looked-at", b -> {
                if (minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                    Block block = minecraft.level.getBlockState(hit.getBlockPos()).getBlock();
                    boolean added = !targets.remove(block) && targets.add(block);
                    status = (added ? "Added " : "Removed ") + BuiltInRegistries.BLOCK.getKey(block).getPath();
                } else status = "Look at a block first";
            });
        }

        void button(int x, int y, int w, String text, Button.OnPress action) {
            addRenderableWidget(Button.builder(Component.literal(text), action).bounds(x, y, w, 20).build());
        }

        String label(Mod m) { return (m.on ? "\u00a7a" : "\u00a77") + m.name().replace('_', ' ') + (m.on ? ": ON" : ": OFF"); }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            g.fill(left - 6, top - 16, left + 316, top + 180, 0xC0101020);
            g.fill(left - 6, top - 16, left + 316, top - 14, 0xFF33CCFF);
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, title, width / 2, top - 11, 0xFF33CCFF);
            g.drawCenteredString(font, status, width / 2, top + 168, 0xFFFFFFFF);
        }

        @Override
        public boolean isPauseScreen() { return false; }
    }

    static class BlockPicker extends Screen {
        final Screen parent;
        final Set<Block> targets;
        final List<Block> shown = new ArrayList<>();
        final Button[] rows = new Button[12];
        String query = "";
        int page;

        BlockPicker(Screen parent, Set<Block> targets) {
            super(Component.literal("All blocks"));
            this.parent = parent;
            this.targets = targets;
        }

        @Override
        protected void init() {
            int left = width / 2 - 155, top = Math.max(4, height / 2 - 92);
            EditBox search = new EditBox(font, left, top, 310, 20, Component.literal("Search"));
            search.setValue(query);
            search.setHint(Component.literal("Search blocks"));
            search.setResponder(s -> { query = s; page = 0; refresh(); });
            addRenderableWidget(search);
            for (int i = 0; i < rows.length; i++) {
                int n = i;
                rows[i] = add(left + (i % 2) * 157, top + 24 + (i / 2) * 22, 153, "", b -> {
                    Block block = shown.get(page * rows.length + n);
                    if (!targets.remove(block)) targets.add(block);
                    refresh();
                });
            }
            add(left, top + 158, 100, "< Prev", b -> { page--; refresh(); });
            add(left + 105, top + 158, 100, "Back", b -> onClose());
            add(left + 210, top + 158, 100, "Next >", b -> { page++; refresh(); });
            refresh();
        }

        Button add(int x, int y, int w, String text, Button.OnPress action) {
            return addRenderableWidget(Button.builder(Component.literal(text), action).bounds(x, y, w, 20).build());
        }

        void refresh() {
            String q = query.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
            shown.clear();
            for (Block b : BuiltInRegistries.BLOCK)
                if (!b.defaultBlockState().isAir() && BuiltInRegistries.BLOCK.getKey(b).getPath().contains(q))
                    shown.add(b);
            page = Math.max(0, Math.min(page, (shown.size() - 1) / rows.length));
            for (int i = 0; i < rows.length; i++) {
                int index = page * rows.length + i;
                rows[i].visible = index < shown.size();
                if (!rows[i].visible) continue;
                Block b = shown.get(index);
                rows[i].setMessage(Component.literal((targets.contains(b) ? "\u00a7a" : "\u00a77")
                    + BuiltInRegistries.BLOCK.getKey(b).getPath().replace('_', ' ')));
            }
        }

        @Override
        public void onClose() { minecraft.setScreen(parent); }

        @Override
        public boolean isPauseScreen() { return false; }
    }
}
