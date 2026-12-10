package com.limelight;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.binding.input.GameInputDevice;
import com.limelight.binding.input.KeyboardTranslator;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.utils.KeyConfigHelper;
import com.limelight.utils.KeyMapper;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Options for the ongoing stream, shown on the back action in the game activity.
 * <p>
 * A panel docked to the right edge (a bottom sheet on narrow portrait screens) with the
 * stream's name and settings, quick toggles that show whether they are on, and rows that run
 * an action or open a page inside the panel. Back goes up one page, then closes the panel.
 * The actions that end the stream sit apart at the top, under the stream's settings.
 */
public class GameMenu implements Game.GameMenuCallbacks {

    public static final long KEY_UP_DELAY = 25;
    private static final long TEST_GAME_FOCUS_DELAY = 10;
    private static final int SIDE_PANEL_WIDTH_DP = 380;
    private static final int BOTTOM_SHEET_MAX_WIDTH_DP = 600;

    public static final String PREF_NAME = "specialPrefs"; // SharedPreferences的名称

    public static final String KEY_NAME = "special_key"; // 要保存的键名称

    /** An action that an input device adds to the menu. */
    public static class MenuOption {
        private final String label;
        private final boolean withGameFocus;
        private final Runnable runnable;

        public MenuOption(String label, boolean withGameFocus, Runnable runnable) {
            this.label = label;
            this.withGameFocus = withGameFocus;
            this.runnable = runnable;
        }

        public MenuOption(String label, Runnable runnable) {
            this(label, false, runnable);
        }
    }

    private interface Value<T> {
        T get();
    }

    private interface PageFactory {
        Page create();
    }

    /** One entry of a page: runs an action, flips a toggle that stays open, or opens a page. */
    private static class Item {
        final int iconRes;
        final String label;
        Runnable action;
        boolean withGameFocus;
        boolean keepOpen;
        Value<Boolean> state;
        Value<String> value;
        PageFactory page;

        Item(int iconRes, String label) {
            this.iconRes = iconRes;
            this.label = label;
        }

        /** Closes the menu and runs the action, once the stream has focus again if asked. */
        Item runs(boolean withGameFocus, Runnable action) {
            this.action = action;
            this.withGameFocus = withGameFocus;
            return this;
        }

        /** Runs the action with the menu left open, then shows the new state. */
        Item toggles(Value<Boolean> state, Runnable action) {
            this.state = state;
            this.action = action;
            this.keepOpen = true;
            return this;
        }

        Item staysOpen(Runnable action) {
            this.action = action;
            this.keepOpen = true;
            return this;
        }

        Item opens(PageFactory page) {
            this.page = page;
            return this;
        }

        Item shows(Value<String> value) {
            this.value = value;
            return this;
        }
    }

    private static class Page {
        final String title;
        final List<Item> tiles = new ArrayList<>();
        final List<Item> items = new ArrayList<>();

        Page(String title) {
            this.title = title;
        }
    }

    private final Game game;
    private final Context dialogScreenContext;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Deque<PageFactory> pages = new ArrayDeque<>();
    private final List<Runnable> stateUpdaters = new ArrayList<>();
    private GameInputDevice device;

    private Dialog currentDialog;
    private LayoutInflater inflater;
    private ImageView backView;
    private TextView titleView;
    private TextView subtitleView;
    private TextView statsView;
    private LinearLayout tilesView;
    private ScrollView scrollView;
    private LinearLayout itemsView;
    private View dividerView;
    private View sessionActionsView;

    public GameMenu(Game game, Context dialogScreenContext) {
        this.game = game;
        this.dialogScreenContext = dialogScreenContext;
    }

    public GameMenu(Game game) {
        this.game = game;
        this.dialogScreenContext = game;
    }

    private String getString(int id) {
        return game.getResources().getString(id);
    }

    private void sendKeys(short[] keys) {
        game.sendKeys(keys);
    }

    private void runWithGameFocus(Runnable runnable) {
        // Ensure that the Game activity is still active (not finished)
        if (game.isFinishing()) {
            return;
        }
        // Check if the game window has focus again, if not try again after delay
        if (!game.hasWindowFocus() && dialogScreenContext instanceof Game) {
            handler.postDelayed(() -> runWithGameFocus(runnable), TEST_GAME_FOCUS_DELAY);
            return;
        }
        // Game Activity has focus, run runnable
        runnable.run();
    }

    // ---- Pages ----

    private Page buildMainPage() {
        Page page = new Page(getString(R.string.quick_menu_title));

        page.tiles.add(new Item(R.drawable.ic_qm_stats, getString(R.string.quick_menu_tile_stats))
                .toggles(game::isHudVisible, game::toggleHUD));
        page.tiles.add(new Item(R.drawable.ic_zoom_toggle, getString(R.string.quick_menu_tile_zoom))
                .toggles(game::isZoomModeEnabled, game::toggleZoomMode));
        page.tiles.add(new Item(R.drawable.ic_settings_keyboard, getString(R.string.quick_menu_tile_keyboard))
                .runs(true, game::toggleKeyboard));
        if (game.allowChangeMouseMode) {
            page.tiles.add(new Item(R.drawable.ic_settings_mouse, getString(R.string.quick_menu_tile_mouse))
                    .runs(true, () -> game.selectMouseMode(dialogScreenContext)));
        }

        page.items.add(new Item(R.drawable.ic_keyboard_setting, getString(R.string.game_menu_send_keys))
                .opens(this::buildSpecialKeysPage));

        ArrayList<String> serverCmds = game.getServerCmds();
        Item serverCmdItem = new Item(R.drawable.ic_qm_code, getString(R.string.game_menu_server_cmd));
        if (serverCmds == null || serverCmds.isEmpty()) {
            serverCmdItem.shows(() -> getString(R.string.quick_menu_server_cmd_none))
                    .staysOpen(() -> Toast.makeText(dialogScreenContext,
                            R.string.game_dialog_message_server_cmd_empty, Toast.LENGTH_LONG).show());
        } else {
            serverCmdItem.shows(() -> String.valueOf(serverCmds.size()))
                    .opens(() -> buildServerCmdPage(serverCmds));
        }
        page.items.add(serverCmdItem);

        page.items.add(new Item(R.drawable.ic_qm_upload, getString(R.string.game_menu_upload_clipboard))
                .runs(true, () -> game.sendClipboard(true)));
        page.items.add(new Item(R.drawable.ic_qm_download, getString(R.string.game_menu_fetch_clipboard))
                .runs(true, () -> game.getClipboard(0)));
        page.items.add(new Item(R.drawable.ic_settings_gamepad, getString(R.string.quick_menu_controls))
                .opens(this::buildControlsPage));
        page.items.add(new Item(R.drawable.ic_qm_apps, getString(R.string.game_menu_task_manager))
                .runs(true, () -> sendKeys(new short[]{KeyboardTranslator.VK_LCONTROL, KeyboardTranslator.VK_LSHIFT, KeyboardTranslator.VK_ESCAPE})));
        if (dialogScreenContext == game) {
            page.items.add(new Item(R.drawable.ic_qm_rotate, getString(R.string.game_menu_rotate_screen))
                    .runs(true, game::rotateScreen));
        }
        return page;
    }

    private Page buildControlsPage() {
        Page page = new Page(getString(R.string.quick_menu_controls));

        page.items.add(new Item(R.drawable.ic_qm_bubble, getString(R.string.quick_menu_floating_button))
                .toggles(game::isFloatingButtonVisible, game::toggleFloatingButtonVisibility));
        page.items.add(new Item(R.drawable.ic_keyboard_setting, getString(R.string.quick_menu_special_keys))
                .toggles(game::isSpecialKeysVisible, game::toggleKeyboardController));
        if (!game.isOnExternalDisplay()) {
            page.items.add(new Item(R.drawable.ic_settings_gamepad, getString(R.string.quick_menu_onscreen_controller))
                    .toggles(game::isOnScreenControllerVisible, game::toggleVirtualController));
        }
        page.items.add(new Item(R.drawable.ic_fullscreen_keyboard, getString(R.string.quick_menu_full_keyboard))
                .toggles(game::isFullKeyboardVisible, game::toggleFullKeyboard));
        page.items.add(new Item(R.drawable.ic_qm_touch, getString(R.string.quick_menu_touch_sensitivity))
                .toggles(game::isTouchSensitivityEnabled, game::switchTouchSensitivity));

        if (device != null) {
            for (MenuOption option : device.getGameMenuOptions()) {
                if (option.runnable != null) {
                    page.items.add(new Item(R.drawable.ic_settings_gamepad, option.label)
                            .runs(option.withGameFocus, option.runnable));
                }
            }
        }
        return page;
    }

    private Page buildServerCmdPage(ArrayList<String> serverCmds) {
        Page page = new Page(getString(R.string.game_menu_server_cmd));
        for (int i = 0; i < serverCmds.size(); i++) {
            final int cmdId = i;
            page.items.add(new Item(R.drawable.ic_qm_code, serverCmds.get(i))
                    .runs(true, () -> game.sendExecServerCmd(cmdId)));
        }
        return page;
    }

    private Item keyItem(int labelRes, int... keys) {
        short[] keyCodes = new short[keys.length];
        for (int i = 0; i < keys.length; i++) {
            keyCodes[i] = (short) keys[i];
        }
        return keyItem(getString(labelRes), keyCodes);
    }

    private Item keyItem(String label, short[] keys) {
        return new Item(0, label).runs(true, () -> sendKeys(keys));
    }

    private Page buildSpecialKeysPage() {
        Page page = new Page(getString(R.string.game_menu_send_keys));
        List<Item> items = page.items;

        if (!PreferenceConfiguration.readPreferences(game).disableDefaultExtraKeys) {
            items.add(keyItem(R.string.game_menu_send_keys_esc, KeyboardTranslator.VK_ESCAPE));
            items.add(keyItem(R.string.game_menu_send_keys_f11, KeyboardTranslator.VK_F11));
            items.add(keyItem(R.string.game_menu_send_keys_alt_f4, KeyboardTranslator.VK_LMENU, KeyboardTranslator.VK_F4));
            items.add(keyItem(R.string.game_menu_send_keys_alt_enter, KeyboardTranslator.VK_LMENU, KeyboardTranslator.VK_RETURN));
            items.add(keyItem(R.string.game_menu_send_keys_ctrl_v, KeyboardTranslator.VK_LCONTROL, KeyboardTranslator.VK_V));
            items.add(keyItem(R.string.game_menu_send_keys_win, KeyboardTranslator.VK_LWIN));
            items.add(keyItem(R.string.game_menu_send_keys_win_d, KeyboardTranslator.VK_LWIN, KeyboardTranslator.VK_D));
            items.add(keyItem(R.string.game_menu_send_keys_win_g, KeyboardTranslator.VK_LWIN, KeyboardTranslator.VK_G));
            items.add(keyItem(R.string.game_menu_send_keys_ctrl_alt_tab, KeyboardTranslator.VK_LCONTROL, KeyboardTranslator.VK_LMENU, KeyboardTranslator.VK_TAB));
            items.add(keyItem(R.string.game_menu_send_keys_shift_tab, KeyboardTranslator.VK_LSHIFT, KeyboardTranslator.VK_TAB));
            items.add(keyItem(R.string.game_menu_send_keys_win_shift_left, KeyboardTranslator.VK_LWIN, KeyboardTranslator.VK_LSHIFT, KeyboardTranslator.VK_LEFT));
            items.add(keyItem(R.string.game_menu_send_keys_ctrl_alt_shift_f1, KeyboardTranslator.VK_LCONTROL, KeyboardTranslator.VK_LMENU, KeyboardTranslator.VK_LSHIFT, KeyboardTranslator.VK_F1));
            items.add(keyItem(R.string.game_menu_send_keys_ctrl_alt_shift_f12, KeyboardTranslator.VK_LCONTROL, KeyboardTranslator.VK_LMENU, KeyboardTranslator.VK_LSHIFT, KeyboardTranslator.VK_F12));
            items.add(keyItem(R.string.game_menu_send_keys_alt_b, KeyboardTranslator.VK_LWIN, KeyboardTranslator.VK_LMENU, KeyboardTranslator.VK_B));
        }

        // Custom shortcuts imported in the settings
        SharedPreferences preferences = game.getSharedPreferences(PREF_NAME, Activity.MODE_PRIVATE);
        String value = preferences.getString(KEY_NAME, "");

        if (!TextUtils.isEmpty(value)) {
            try {
                KeyConfigHelper.ShortcutFile shortcutFile = KeyConfigHelper.parseShortcutFile(value);
                if (shortcutFile != null && shortcutFile.data != null) {
                    for (KeyConfigHelper.Shortcut sc : shortcutFile.data) {
                        List<String> keys = sc.keys;
                        short[] keyCodes = new short[keys.size()];

                        for (int i = 0; i < keys.size(); i++) {
                            String code = keys.get(i);
                            int keycode;

                            if (code.startsWith("0x")) {               // literal hex value
                                keycode = Integer.parseInt(code.substring(2), 16);
                            } else if (code.startsWith("VK_")) {       // symbolic constant in KeyMapper
                                Field field = KeyMapper.class.getDeclaredField(code);
                                keycode = field.getInt(null);
                            } else {                                   // unsupported
                                throw new IllegalArgumentException("Unknown key code: " + code);
                            }
                            keyCodes[i] = (short) keycode;
                        }

                        items.add(keyItem(sc.name, keyCodes));
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
                Toast.makeText(game, getString(R.string.wrong_import_format), Toast.LENGTH_SHORT).show();
            }
        }
        return page;
    }

    // ---- Panel ----

    private int dp(int value) {
        return Math.round(value * dialogScreenContext.getResources().getDisplayMetrics().density);
    }

    private int color(int res) {
        return inflater.getContext().getResources().getColor(res);
    }

    private void createDialog() {
        Context themedContext = new ContextThemeWrapper(dialogScreenContext, game.getApplicationInfo().theme);
        inflater = LayoutInflater.from(themedContext);

        Dialog dialog = new Dialog(themedContext);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        View root = inflater.inflate(R.layout.quick_menu_panel, null);
        backView = root.findViewById(R.id.quick_menu_back);
        titleView = root.findViewById(R.id.quick_menu_title);
        subtitleView = root.findViewById(R.id.quick_menu_subtitle);
        statsView = root.findViewById(R.id.quick_menu_stats);
        tilesView = root.findViewById(R.id.quick_menu_toggles);
        scrollView = root.findViewById(R.id.quick_menu_scroll);
        itemsView = root.findViewById(R.id.quick_menu_items);
        dividerView = root.findViewById(R.id.quick_menu_divider);
        sessionActionsView = root.findViewById(R.id.quick_menu_session_actions);

        backView.setImageTintList(ColorStateList.valueOf(color(R.color.settings_on_surface)));
        backView.setOnClickListener(v -> goBack());
        root.findViewById(R.id.quick_menu_disconnect).setOnClickListener(v -> {
            hideMenu();
            game.disconnect();
        });
        // quit() asks for confirmation itself
        root.findViewById(R.id.quick_menu_quit).setOnClickListener(v -> {
            hideMenu();
            game.quit();
        });

        dialog.setContentView(root);
        dialog.setOnCancelListener(d -> hideMenu());
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if ((keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B) && pages.size() > 1) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    goBack();
                }
                return true;
            }
            return false;
        });

        Window window = dialog.getWindow();
        if (window != null) {
            Configuration config = dialogScreenContext.getResources().getConfiguration();
            DisplayMetrics metrics = dialogScreenContext.getResources().getDisplayMetrics();
            boolean bottomSheet = config.orientation == Configuration.ORIENTATION_PORTRAIT
                    && config.screenWidthDp < BOTTOM_SHEET_MAX_WIDTH_DP;

            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.setDimAmount(0.4f);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams params = window.getAttributes();
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(params);
            }

            if (bottomSheet) {
                root.setBackgroundResource(R.drawable.quick_menu_panel_bottom);
                window.setGravity(Gravity.BOTTOM);
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(metrics.heightPixels * 0.75f));
                window.setWindowAnimations(R.style.QuickMenuBottomAnimation);
            } else {
                int width = Math.min(dp(SIDE_PANEL_WIDTH_DP), Math.round(metrics.widthPixels * 0.6f));
                window.setGravity(Gravity.END);
                window.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT);
                window.setWindowAnimations(R.style.QuickMenuSideAnimation);
            }
        }
        currentDialog = dialog;
    }

    /** Shows the dialog without bringing back the system bars the stream hides. */
    private void showDialogImmersive() {
        Window window = currentDialog.getWindow();
        if (window == null || !(dialogScreenContext instanceof Activity)) {
            currentDialog.show();
            return;
        }
        window.setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        currentDialog.show();
        window.getDecorView().setSystemUiVisibility(
                ((Activity) dialogScreenContext).getWindow().getDecorView().getSystemUiVisibility());
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    }

    private void render() {
        Page page = pages.peek().create();
        boolean main = pages.size() == 1;
        stateUpdaters.clear();

        backView.setVisibility(main ? View.GONE : View.VISIBLE);
        if (main) {
            String title = game.getStreamTitle();
            titleView.setText(title != null ? title : page.title);
            setTextOrHide(subtitleView, title != null ? game.getStreamSubtitle() : null);
            setTextOrHide(statsView, game.getStreamSummary());
        } else {
            titleView.setText(page.title);
            subtitleView.setVisibility(View.GONE);
            statsView.setVisibility(View.GONE);
        }

        tilesView.removeAllViews();
        for (Item item : page.tiles) {
            tilesView.addView(createTile(item));
        }
        tilesView.setVisibility(page.tiles.isEmpty() ? View.GONE : View.VISIBLE);

        itemsView.removeAllViews();
        for (Item item : page.items) {
            itemsView.addView(createRow(item));
        }

        dividerView.setVisibility(main ? View.VISIBLE : View.GONE);
        sessionActionsView.setVisibility(main ? View.VISIBLE : View.GONE);
        updateStates();

        scrollView.scrollTo(0, 0);
        View first = tilesView.getChildCount() > 0 ? tilesView.getChildAt(0)
                : itemsView.getChildCount() > 0 ? itemsView.getChildAt(0) : backView;
        // After layout, so the key that opened the menu or the page cannot select the first entry
        handler.post(first::requestFocus);
    }

    private static void setTextOrHide(TextView view, String text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    private View createTile(Item item) {
        View tile = inflater.inflate(R.layout.quick_menu_tile, tilesView, false);
        ImageView icon = tile.findViewById(R.id.quick_menu_tile_icon);
        TextView label = tile.findViewById(R.id.quick_menu_tile_label);
        TextView state = tile.findViewById(R.id.quick_menu_tile_state);

        icon.setImageResource(item.iconRes);
        label.setText(item.label);
        tile.setContentDescription(item.label);
        tile.setOnClickListener(v -> onItemClick(item));

        int onColor = color(R.color.settings_on_primary_container);
        int offColor = color(R.color.settings_on_surface);
        int offStateColor = color(R.color.settings_on_surface_variant);
        if (item.state != null) {
            stateUpdaters.add(() -> {
                Boolean on = item.state.get();
                boolean isOn = on != null && on;
                tile.setActivated(isOn);
                icon.setImageTintList(ColorStateList.valueOf(isOn ? onColor : offColor));
                label.setTextColor(isOn ? onColor : offColor);
                state.setTextColor(isOn ? onColor : offStateColor);
                state.setText(on == null ? "" : getString(isOn ? R.string.quick_menu_on : R.string.quick_menu_off));
            });
        } else {
            icon.setImageTintList(ColorStateList.valueOf(offColor));
            // Keeps every tile the same height
            state.setVisibility(View.INVISIBLE);
        }
        return tile;
    }

    private View createRow(Item item) {
        View row = inflater.inflate(R.layout.quick_menu_row, itemsView, false);
        ImageView icon = row.findViewById(R.id.quick_menu_row_icon);
        TextView label = row.findViewById(R.id.quick_menu_row_label);
        TextView value = row.findViewById(R.id.quick_menu_row_value);
        ImageView chevron = row.findViewById(R.id.quick_menu_row_chevron);

        if (item.iconRes != 0) {
            icon.setImageResource(item.iconRes);
            icon.setImageTintList(ColorStateList.valueOf(color(R.color.settings_on_surface_variant)));
        } else {
            icon.setVisibility(View.GONE);
        }
        label.setText(item.label);
        if (item.page != null) {
            chevron.setImageTintList(ColorStateList.valueOf(color(R.color.settings_on_surface_variant)));
            chevron.setVisibility(View.VISIBLE);
        }
        row.setOnClickListener(v -> onItemClick(item));

        int onColor = color(R.color.settings_primary);
        int offColor = color(R.color.settings_on_surface_variant);
        if (item.state != null) {
            stateUpdaters.add(() -> {
                Boolean on = item.state.get();
                setTextOrHide(value, on == null ? null : getString(on ? R.string.quick_menu_on : R.string.quick_menu_off));
                value.setTextColor(on != null && on ? onColor : offColor);
            });
        } else if (item.value != null) {
            stateUpdaters.add(() -> setTextOrHide(value, item.value.get()));
        }
        return row;
    }

    private void updateStates() {
        for (Runnable updater : stateUpdaters) {
            updater.run();
        }
    }

    private void onItemClick(Item item) {
        if (item.page != null) {
            pages.push(item.page);
            render();
            return;
        }
        if (item.action == null) {
            return;
        }
        if (item.keepOpen) {
            item.action.run();
            updateStates();
            // Some toggles create their views first and change state a moment later
            handler.postDelayed(() -> {
                if (isMenuOpen()) {
                    updateStates();
                }
            }, 150);
            return;
        }
        hideMenu();
        if (item.withGameFocus) {
            runWithGameFocus(item.action);
        } else {
            item.action.run();
        }
    }

    private void goBack() {
        if (pages.size() > 1) {
            pages.pop();
            render();
        } else {
            hideMenu();
        }
    }

    @Override
    public void showMenu(GameInputDevice device) {
        hideMenu();
        this.device = device;
        pages.clear();
        pages.push(this::buildMainPage);
        createDialog();
        render();
        showDialogImmersive();
    }

    @Override
    public void hideMenu() {
        if (currentDialog != null && currentDialog.isShowing()) {
            currentDialog.dismiss();
        }
        currentDialog = null;
    }

    @Override
    public boolean isMenuOpen() {
        return currentDialog != null && currentDialog.isShowing();
    }
}
