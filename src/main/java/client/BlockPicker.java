package client;

import java.util.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;

public class BlockPicker extends Screen {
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
