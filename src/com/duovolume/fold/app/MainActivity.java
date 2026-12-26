package com.duovolume.fold.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.duovolume.fold.R;
import com.duovolume.fold.Version;
import com.duovolume.fold.core.ComboMode;
import com.duovolume.fold.core.Config;
import com.duovolume.fold.core.Panel;
import com.duovolume.fold.core.SwapTable;
import com.duovolume.fold.core.VolumeKeys;

import io.github.libxposed.service.XposedService;

public final class MainActivity extends Activity {
    private static final long POLL_MS = 1000;
    /** 框架在应用启动后才把服务送过来，这段时间内不急着说没激活。 */
    private static final long CONNECT_GRACE_MS = 2500;
    private static final String[] POSES = {"正着拿", "左转 90°", "倒过来", "右转 90°"};
    private static final String STATE_TEST = "test";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::poll;
    private final View[][] cells = new View[2][4];

    private App app;
    private long createdAt;
    private boolean queried;
    private SystemStatus status;
    private Config config = Config.DEFAULT;

    private TextView headline;
    private TextView detail;
    private View keys;
    private TextView tileUp;
    private TextView tileDown;
    private TextView testResult;
    private Button flipCurrent;
    private Switch enabled;
    private Switch gravity;
    private Switch screenOff;
    private RadioGroup combos;
    private Button resetTable;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        app = (App) getApplication();
        createdAt = SystemClock.uptimeMillis();
        setContentView(R.layout.activity_main);
        findViewById(R.id.root).setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });

        headline = findViewById(R.id.headline);
        detail = findViewById(R.id.detail);
        keys = findViewById(R.id.keys);
        tileUp = findViewById(R.id.tile_up);
        tileDown = findViewById(R.id.tile_down);
        testResult = findViewById(R.id.test_result);
        flipCurrent = findViewById(R.id.flip_current);
        enabled = findViewById(R.id.enabled);
        gravity = findViewById(R.id.gravity);
        screenOff = findViewById(R.id.screen_off);
        combos = findViewById(R.id.combos);
        resetTable = findViewById(R.id.reset_table);

        bindSwitch(enabled, Config.KEY_ENABLED);
        bindSwitch(gravity, Config.KEY_FOLLOW_GRAVITY);
        bindSwitch(screenOff, Config.KEY_KEEP_WHEN_SCREEN_OFF);
        for (ComboMode mode : ComboMode.values()) {
            comboButton(mode).setOnClickListener(v -> save(Config.KEY_COMBO_MODE, mode.name()));
        }
        buildCells(findViewById(R.id.inner_cells), Panel.INNER);
        buildCells(findViewById(R.id.outer_cells), Panel.OUTER);
        flipCurrent.setOnClickListener(v -> toggle(status.panel(), status.rotation()));
        resetTable.setOnClickListener(v -> saveTable(SwapTable.DEFAULT));
        findViewById(R.id.diagnostics).setOnClickListener(v -> copyDiagnostics());

        if (saved != null) testResult.setText(saved.getCharSequence(STATE_TEST));
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putCharSequence(STATE_TEST, testResult.getText());
    }

    @Override
    protected void onResume() {
        super.onResume();
        app.setOnConnectionChanged(this::render);
        poll();
    }

    @Override
    protected void onPause() {
        app.setOnConnectionChanged(null);
        handler.removeCallbacks(poll);
        super.onPause();
    }

    /** 事件照常往下走，让系统真的调音量，这样能同时看到音量条往哪边动。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean volume = code == VolumeKeys.KEYCODE_UP || code == VolumeKeys.KEYCODE_DOWN;
        if (volume && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            int physical = VolumeKeys.physicalKeyCode(event.getScanCode());
            String source = physical == 0 ? "其他设备的音量键"
                    : getString(physical == VolumeKeys.KEYCODE_UP ? R.string.key_up : R.string.key_down);
            testResult.setText("刚才按的是" + source + "，生效为「" + effect(code) + "」");
        }
        return super.dispatchKeyEvent(event);
    }

    // ---- 读写设置 ----

    private void bindSwitch(Switch view, String key) {
        // 用点击而不是状态变化监听，render() 里回填开关时就不会误写配置。
        view.setOnClickListener(v -> {
            SharedPreferences prefs = app.prefs();
            if (prefs != null) prefs.edit().putBoolean(key, view.isChecked()).apply();
            afterSave();
        });
    }

    private void toggle(Panel panel, int rotation) {
        saveTable(config.table().toggled(panel, rotation));
    }

    private void saveTable(SwapTable table) {
        save(Config.KEY_TABLE, table.toString());
    }

    private void save(String key, String value) {
        SharedPreferences prefs = app.prefs();
        if (prefs != null) prefs.edit().putString(key, value).apply();
        afterSave();
    }

    private RadioButton comboButton(ComboMode mode) {
        return (RadioButton) combos.getChildAt(mode.ordinal());
    }

    private void afterSave() {
        render();
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, 150);
    }

    // ---- 状态 ----

    private void poll() {
        handler.removeCallbacks(poll);
        SystemStatus.query(this, handler, result -> {
            queried = true;
            status = result;
            render();
        });
        handler.postDelayed(poll, POLL_MS);
    }

    private void render() {
        if (isDestroyed()) return;
        SharedPreferences prefs = app.prefs();
        boolean connected = prefs != null;
        if (connected) config = Config.read(prefs);

        renderHeadline(connected);
        boolean live = status != null;
        keys.setVisibility(live ? View.VISIBLE : View.GONE);
        if (live) {
            renderTile(tileUp, R.string.key_up, status.swap() ? VolumeKeys.KEYCODE_DOWN : VolumeKeys.KEYCODE_UP);
            renderTile(tileDown, R.string.key_down, status.swap() ? VolumeKeys.KEYCODE_UP : VolumeKeys.KEYCODE_DOWN);
        }

        for (Switch view : new Switch[]{enabled, gravity, screenOff}) view.setEnabled(connected);
        for (ComboMode mode : ComboMode.values()) comboButton(mode).setEnabled(connected);
        enabled.setChecked(config.enabled());
        gravity.setChecked(config.followGravity());
        combos.check(comboButton(config.comboMode()).getId());
        screenOff.setChecked(config.keepWhenScreenOff());
        resetTable.setEnabled(connected);
        flipCurrent.setEnabled(connected && live && status.hasPosture());
        renderCells(Panel.INNER, connected);
        renderCells(Panel.OUTER, connected);
    }

    private void renderHeadline(boolean connected) {
        if (status != null) {
            headline.setText(headlineFor(status));
            detail.setText(detailFor(status));
        } else if (!queried || !connected && SystemClock.uptimeMillis() - createdAt < CONNECT_GRACE_MS) {
            headline.setText("正在连接…");
            detail.setText("");
        } else if (connected) {
            headline.setText("系统框架还没有加载模块");
            detail.setText("刚启用的话，在 Vector 里确认作用域勾选了「系统框架」，然后软重启。不要完整重启，那样会丢掉临时 root。\n\n软重启过还是这样，说明模块为了保护手机自动停用了，原因写在 Vector 的日志里。不要反复软重启去试：手机刚才自己连续重启过的，先在 Vector 里关掉模块；其他情况按使用说明的「自动停用」处理。");
        } else {
            headline.setText("模块没有激活");
            detail.setText("在 Vector 里启用 DuoVolume，作用域勾选「系统框架」，然后软重启。如果刚完整重启过手机，先重新获取临时 root。");
        }
        boolean trouble = status != null && !status.problems().isEmpty();
        detail.setTextColor(getColor(trouble ? R.color.warning : R.color.text_secondary));
    }

    private String headlineFor(SystemStatus s) {
        return switch (s.reason()) {
            case TABLE, SCREEN_OFF_KEPT -> s.swap() ? "两个键已互换" : "按出厂方向";
            case SCREEN_OFF_PHYSICAL -> "按出厂方向";
            case DISABLED -> "已关闭";
            case RESCUE_HISTORY, NO_KEY_DEVICE, UNKNOWN_POSTURE, HOOK_MISSING, APPLY_FAILED -> "没有生效";
        };
    }

    private String detailFor(SystemStatus s) {
        String text = switch (s.reason()) {
            case TABLE, SCREEN_OFF_KEPT, SCREEN_OFF_PHYSICAL, DISABLED ->
                    s.hasPosture() ? panelName(s.panel()) + "，" + POSES[s.panel().quarterTurns(s.rotation())] : "";
            case RESCUE_HISTORY -> "手机里留着以前反复崩溃的自救记录，这时系统框架再崩一次，就可能自动清理数据，所以模块没有加载，按键保持出厂方向。\n\n让手机再正常用 1 个多小时（息屏休眠不算），然后在 Vector 里软重启一次，正常情况下系统会清掉这份记录。如果还是这样，就先停用模块，不要反复软重启。";
            case NO_KEY_DEVICE -> "没有找到机身的音量键设备，按键保持出厂方向。";
            case UNKNOWN_POSTURE -> "认不出当前是哪块屏幕，按键保持出厂方向。";
            case HOOK_MISSING -> "系统版本变了，必需的钩子没有装上，按键保持出厂方向。";
            case APPLY_FAILED -> "系统拒绝了按键映射，模块会改回出厂方向，没改成的话，转屏或亮屏时再试。如果两个键一直是同一个方向，软重启就能恢复。";
        };
        if (s.version() != Version.CODE) text += "\n新版本已经装好，在 Vector 里软重启后生效。";
        return s.problems().isEmpty() ? text : text + "\n" + s.problems();
    }

    private String panelName(Panel panel) {
        return getString(panel == Panel.INNER ? R.string.inner : R.string.outer);
    }

    private void renderTile(TextView tile, int name, int keyCode) {
        tile.setText(getString(name) + "\n" + effect(keyCode));
        tile.setActivated(keyCode == VolumeKeys.KEYCODE_UP);
    }

    private String effect(int keyCode) {
        return getString(keyCode == VolumeKeys.KEYCODE_UP ? R.string.volume_up : R.string.volume_down);
    }

    // ---- 8 格方向表 ----

    private void buildCells(LinearLayout row, Panel panel) {
        int gap = Math.round(3 * getResources().getDisplayMetrics().density);
        int padding = Math.round(12 * getResources().getDisplayMetrics().density);
        for (int turns = 0; turns < POSES.length; turns++) {
            int rotation = panel.rotationFor(turns);
            TextView cell = new TextView(this);
            cell.setBackgroundResource(R.drawable.pose_cell);
            cell.setTextColor(getColorStateList(R.color.key_tile_text));
            cell.setTextSize(13);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, padding, 0, padding);
            cell.setOnClickListener(v -> toggle(panel, rotation));
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            params.setMargins(gap, 2 * gap, gap, 0);
            row.addView(cell, params);
            cells[panel.ordinal()][turns] = cell;
        }
    }

    private void renderCells(Panel panel, boolean connected) {
        for (int turns = 0; turns < POSES.length; turns++) {
            int rotation = panel.rotationFor(turns);
            boolean swapped = config.table().shouldSwap(panel, rotation);
            TextView cell = (TextView) cells[panel.ordinal()][turns];
            cell.setText(POSES[turns] + "\n" + (swapped ? "互换" : "原样"));
            cell.setActivated(swapped);
            cell.setSelected(status != null && status.panel() == panel && status.rotation() == rotation);
            cell.setEnabled(connected);
            cell.setAlpha(connected ? 1f : 0.4f);
        }
    }

    // ---- 诊断 ----

    private void copyDiagnostics() {
        StringBuilder text = new StringBuilder()
                .append("DuoVolume ").append(Version.NAME).append(" (").append(Version.CODE).append(")\n")
                .append(Build.DEVICE).append(" / ").append(Build.VERSION.INCREMENTAL)
                .append(" / SDK ").append(Build.VERSION.SDK_INT).append('\n');
        XposedService service = app.service();
        try {
            text.append("框架: ").append(service == null ? "未连接"
                    : service.getFrameworkName() + " " + service.getFrameworkVersion() + "，作用域 " + service.getScope());
        } catch (RuntimeException e) {
            text.append("框架: ").append(e);
        }
        text.append("\n设置: ").append(config)
                .append("\n系统侧: ").append(status == null ? "没有回应" : status)
                .append("\n按键测试: ").append(testResult.getText());
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("DuoVolume", text));
        toast(getString(R.string.copied));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
