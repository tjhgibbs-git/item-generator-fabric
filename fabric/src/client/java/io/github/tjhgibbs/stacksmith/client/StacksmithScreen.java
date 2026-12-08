package io.github.tjhgibbs.stacksmith.client;

import io.github.tjhgibbs.stacksmith.client.ui.Chip;
import io.github.tjhgibbs.stacksmith.client.ui.ScrollPane;
import io.github.tjhgibbs.stacksmith.client.ui.SuggestBox;
import io.github.tjhgibbs.stacksmith.client.ui.Theme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared plumbing for Stacksmith's screens: scroll panes (clipped, with guarded clicks), the
 * id dropdown overlay, toasts, and panel drawing helpers.
 */
public abstract class StacksmithScreen extends Screen {
    protected static final int PAD = 6;

    /** Editors and the independent world browser. */
    public enum Tab {
        SPAWNER("Spawner", "Mob spawners: what they spawn, how often, and how many"),
        MOB("Mob", "Mobs: type, name, gear, behaviour, stats and effects; summon them or put them in a spawner"),
        CHEST("Chests", "Create containers, edit their slots, or find them in your world"),
        ITEM("Item", "Items: name, lore, enchantments and every other component"),
        WORLD("World", "Every spawner and container in this world: find them, go to them, edit one or all alike");

        final String label, tip;

        Tab(String label, String tip) {
            this.label = label;
            this.tip = tip;
        }
    }

    /** Why the World tab is greyed out: it lists what is in the world you're in. */
    static final String WORLD_NEEDED = "Join a world to list its spawners and containers.";

    /** The tab the key reopens. */
    static Tab lastTab = Tab.SPAWNER;

    /** The World tab's two lists (spawners, containers). */
    interface WorldList {
    }

    static Screen open(Tab tab, Screen parent) {
        if (tab == Tab.WORLD && !SpawnerIndex.available()) return new SpawnerEditorScreen(parent);
        // An editor opened from a World list returns there; other tabs don't stack on it.
        if (parent instanceof WorldList) parent = ((StacksmithScreen) parent).parent;
        return switch (tab) {
            case CHEST -> new ChestEditorScreen(parent);
            case ITEM -> new ItemEditorScreen(parent);
            case MOB -> new MobEditorScreen(parent);
            case SPAWNER -> new SpawnerEditorScreen(parent);
            case WORLD -> SpawnerWorldScreen.containers ? new ContainerWorldScreen(parent) : new SpawnerWorldScreen(parent);
        };
    }

    /** Width of the header's right-hand buttons (New, Saved… and Import…), for screens adding more. */
    protected static final int HEADER_RIGHT = 60 + 4 + 56 + 4 + 40;

    /**
     * The tab row (top level), New, Saved… and Import…; nested editors pass {@code null} for no tabs.
     * New asks for a second click before it throws away what's being edited.
     */
    protected void header(Tab current, String importTip, Runnable importAction, Runnable savedAction,
                          String newTip, Runnable newAction) {
        worldTabs.clear();
        if (current != null) {
            lastTab = current;
            int navRight = importAction != null || savedAction != null || newAction != null
                    ? width - PAD - HEADER_RIGHT - 4 : width - PAD;
            int total = java.util.Arrays.stream(Tab.values()).mapToInt(t -> font.width(t.label) + 18).sum();
            int x = PAD;
            if (total > navRight - PAD) {
                int w = font.width(current.label) + 28;
                addRenderableWidget(Chip.of(current.label + " v", w, 14,
                        () -> minecraft.setScreenAndShow(new TabPicker(this, current)))
                        .tip("Switch editor or open the World browser").at(x, 5));
                x += w;
            } else {
                for (Tab t : Tab.values()) {
                    int w = font.width(t.label) + 16;
                    Chip tabChip = addRenderableWidget(Chip.of(t.label, w, 14, () -> {
                        if (t != current)
                            minecraft.setScreenAndShow(open(t, parent));
                    }).selected(() -> t == current).tip(t == Tab.WORLD && !SpawnerIndex.available() ? WORLD_NEEDED : t.tip).at(x, 5));
                    if (t == Tab.WORLD) { worldTabs.add(tabChip); tabChip.active = SpawnerIndex.available(); }
                    x += w + 2;
                }
            }
            tabsRight = x;
        }
        if (importAction != null) {
            addRenderableWidget(Chip.of("Import…", 60, 14, importAction).at(width - PAD - 60, 5).tip(importTip));
        }
        if (savedAction != null) {
            addRenderableWidget(Chip.of(savedLabel, 56, 14, savedAction).at(width - PAD - 60 - 4 - 56, 5).tip(savedTip));
        }
        if (newAction != null) {
            newArmedUntil = 0;
            newChip = addRenderableWidget(Chip.of("New", 40, 14, () -> {
                if (System.currentTimeMillis() < newArmedUntil) {
                    newAction.run();
                } else {
                    newArmedUntil = System.currentTimeMillis() + 3000;
                    newChip.setMessage(Component.literal("Sure?"));
                    newChip.color(Theme.BAD);
                    toast(Component.literal("Click New again to start over: unsaved changes are lost"), false);
                }
            }).at(width - PAD - HEADER_RIGHT, 5).tip(newTip + " (click twice)"));
        }
    }

    /** The World tab's Spawners | Containers switch, at the right of the tab row. */
    protected void worldSwitch(boolean containers) {
        SpawnerWorldScreen.containers = containers;
        int cw = 64, sw = 56, x = width - PAD - cw - 2 - sw;
        if (x < tabsRight + 4) return; // too narrow: the Chests tab's Find in world… still gets there
        Chip spawners = addRenderableWidget(Chip.of("Spawners", sw, 14, () -> {
            if (containers) minecraft.setScreenAndShow(new SpawnerWorldScreen(parent));
        }).selected(() -> !containers).at(x, 5).tip(SpawnerIndex.available() ? "Every spawner in this world, grouped by kind" : WORLD_NEEDED));
        spawners.active = SpawnerIndex.available();
        addRenderableWidget(Chip.of("Containers", cw, 14, () -> {
            if (!containers) minecraft.setScreenAndShow(new ContainerWorldScreen(parent));
        }).selected(() -> containers).at(x + sw + 2, 5).tip("Every chest, barrel and shulker box, grouped by contents"));
    }

    /** A compact navigation menu when all tabs and editor actions would collide. */
    private static final class TabPicker extends StacksmithScreen {
        private final Tab current;
        TabPicker(Screen parent, Tab current) { super(Component.literal("Go to"), parent); this.current = current; }
        @Override protected void init() {
            worldTabs.clear();
            int w = Math.min(220, width - 24), x = (width - w) / 2;
            for (int i = 0; i < Tab.values().length; i++) {
                Tab tab = Tab.values()[i];
                Chip tabChip = addRenderableWidget(Chip.of(tab.label, w, 22, () -> {
                    if (tab == current) onClose();
                    else minecraft.setScreenAndShow(open(tab, ((StacksmithScreen) parent).parent));
                }).at(x, 38 + i * 27).selected(() -> tab == current).tip(tab == Tab.WORLD && !SpawnerIndex.available() ? WORLD_NEEDED : tab.tip));
                if (tab == Tab.WORLD) { worldTabs.add(tabChip); tabChip.active = SpawnerIndex.available(); }
            }
            addRenderableWidget(Chip.of("Back", w, 18, this::onClose).at(x, height - 30));
        }
        @Override protected void extractPanels(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
            panel(g, (width - Math.min(244, width)) / 2, 15, Math.min(244, width), height - 26);
            g.centeredText(font, title, width / 2, 23, Theme.ACCENT);
        }
    }

    protected final Screen parent;
    /** The header's Saved… chip; a screen may set these before calling {@link #header}. */
    protected String savedLabel = "Saved…", savedTip = "Save this under a name, or load one you saved";
    protected final List<Chip> worldTabs = new ArrayList<>();
    private Chip newChip;
    /** A text box to focus (all its text selected) on the next tick; see {@link #focusSoon}. */
    private net.minecraft.client.gui.components.EditBox focusNext;
    private int tabsRight = PAD;
    private long newArmedUntil;
    private final List<ScrollPane> panes = new ArrayList<>();
    private Component toast = Component.empty();
    private int toastColor = Theme.TEXT;
    private long toastUntil;

    protected StacksmithScreen(Component title, Screen parent) {
        super(title);
        this.parent = parent;
    }

    /** Registers a pane; its rows' widgets must be added with {@link #addPaneWidgets}. */
    protected ScrollPane pane(ScrollPane p) {
        panes.add(p);
        return p;
    }

    protected void addPaneWidgets(ScrollPane p) {
        for (ScrollPane.Row r : p.rows()) {
            for (AbstractWidget w : r.widgets()) {
                addWidget(w);
            }
        }
    }

    public void toast(Component message, boolean good) {
        toast = message;
        toastColor = good ? Theme.GOOD : Theme.BAD;
        toastUntil = System.currentTimeMillis() + 4000;
    }

    /** Panels behind everything; subclasses draw their frames here. */
    protected abstract void extractPanels(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);

    /** Drawn above widgets and panes (previews that must not be covered). */
    protected void extractOverlays(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY();
        float partialTick = g.partialTicks();
        extractPanels(g, mouseX, mouseY, partialTick);
        super.extractRenderState(g);
        for (ScrollPane p : panes) {
            p.extract(g, mouseX, mouseY, partialTick);
        }
        extractOverlays(g, mouseX, mouseY, partialTick);
        SuggestBox.extractOverlay(g, mouseX, mouseY);
        if (System.currentTimeMillis() < toastUntil) {
            g.nextStratum();
            int tw = font.width(toast) + 12;
            int tx = (width - tw) / 2, ty = height - 68;
            g.fill(tx, ty, tx + tw, ty + 16, 0xE0101418);
            g.outline(tx, ty, tw, 16, toastColor);
            g.centeredText(font, toast, width / 2, ty + 4, Theme.TEXT);
        }
    }

    /** Draws the centred title if it clears the tabs and the header's right-hand buttons. */
    protected void headerTitle(GuiGraphicsExtractor g, int rightEdge) {
        int half = font.width(title) / 2;
        if (width / 2 - half - 4 > tabsRight && width / 2 + half + 4 < rightEdge) {
            g.centeredText(font, title, width / 2, 8, Theme.TEXT);
        }
    }

    protected void headerTitle(GuiGraphicsExtractor g) {
        headerTitle(g, width - PAD - HEADER_RIGHT);
    }

    protected static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, Theme.PANEL);
        g.outline(x - 1, y - 1, w + 2, h + 2, 0xFF000000);
    }

    protected void label(GuiGraphicsExtractor g, String text, int x, int y) {
        g.text(font, text, x, y, Theme.ACCENT, false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (SuggestBox.clickOverlay(event.x(), event.y())) {
            return true;
        }
        for (ScrollPane p : panes) {
            if (p.mouseClickedBar(event.x(), event.y())) {
                return true;
            }
        }
        // Each pane hides its widgets for clicks outside it (nested guards cover every pane).
        java.util.function.BooleanSupplier click = () -> super.mouseClicked(event, doubleClick);
        for (ScrollPane p : panes) {
            java.util.function.BooleanSupplier inner = click;
            click = () -> p.guardClick(event.x(), event.y(), inner);
        }
        boolean handled = click.getAsBoolean();
        if (!handled && getFocused() != null) {
            // Clicking empty space drops focus, so a text box stops eating keys.
            setFocused(null);
        }
        return handled;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        for (ScrollPane p : panes) {
            if (p.mouseDraggedBar(event.y())) {
                return true;
            }
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        panes.forEach(ScrollPane::mouseReleased);
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (SuggestBox.scrollOverlay(x, y, scrollY)) {
            return true;
        }
        // A code area under the pointer scrolls itself first.
        if (super.mouseScrolled(x, y, scrollX, scrollY)) {
            return true;
        }
        for (ScrollPane p : panes) {
            if (p.mouseScrolled(x, y, scrollY)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void setFocused(net.minecraft.client.gui.components.events.GuiEventListener listener) {
        if (listener instanceof io.github.tjhgibbs.stacksmith.client.ui.Chip c && c.isKeepingFocus()
                || listener instanceof io.github.tjhgibbs.stacksmith.client.ui.Swatch s && s.isKeepingFocus()) {
            return;
        }
        super.setFocused(listener);
    }

    /**
     * Focuses {@code box} with its text selected, ready to type over. Deferred to the next tick:
     * called from a button's click, the screen would hand focus back to that button afterwards.
     */
    protected void focusSoon(net.minecraft.client.gui.components.EditBox box) {
        focusNext = box;
    }

    @Override
    public void tick() {
        super.tick();
        worldTabs.forEach(chip -> {
            boolean available = SpawnerIndex.available();
            if (chip.active != available) { chip.active = available; chip.tip(available ? Tab.WORLD.tip : WORLD_NEEDED); }
        });
        if (focusNext != null) {
            if (children().contains(focusNext)) {
                setFocused(focusNext);
                focusNext.moveCursorToEnd(false);
                focusNext.setHighlightPos(0);
            }
            focusNext = null;
        }
        if (newChip != null && newArmedUntil != 0 && System.currentTimeMillis() >= newArmedUntil) {
            newArmedUntil = 0;
            newChip.setMessage(Component.literal("New"));
            newChip.color(Theme.TEXT);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        SuggestBox.closeAll();
        minecraft.setScreenAndShow(parent);
    }
}
