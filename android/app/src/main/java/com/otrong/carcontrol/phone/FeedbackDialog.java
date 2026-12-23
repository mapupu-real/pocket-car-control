package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.ArrayList;
import java.util.List;

/**
 * Native dark/light adaptive dialog for submitting user feedback, sanitized runtime diagnostics,
 * and optional official widget hierarchy snapshots ({@code .pccsnap.json}) to the Feishu Kanban
 * gateway at {@code feedback.otrong.com}.
 */
final class FeedbackDialog {
    private FeedbackDialog() {}

    static void show(Activity activity,
                     GarageApp app,
                     ThemeDialogs dialogs,
                     String availableSnapshotJson,
                     FeedbackUploader.Category initialCategory,
                     String initialSummary,
                     boolean precheckSnapshot) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        ThemeStyles.Palette palette = dialogs.palette();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout body = new LinearLayout(dialogs.context());
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 8));

        TextView intro = makeText(activity,
                "日志已在手机本地自动剔除车架号、车牌、手机号、蓝牙地址与车型大图。无需登录账号即可提交。",
                13f, palette.muted(), false);
        intro.setLineSpacing(dp(activity, 3), 1f);
        body.addView(intro);

        TextView catLabel = makeText(activity, "问题分类", 13.5f, palette.ink(), true);
        addWithTopMargin(body, catLabel, dp(activity, 14));

        final FeedbackUploader.Category[] selectedCategory = new FeedbackUploader.Category[]{
                initialCategory == null ? FeedbackUploader.Category.CONTROL : initialCategory
        };
        List<TextView> chipViews = new ArrayList<>();
        FeedbackUploader.Category[] allCats = FeedbackUploader.Category.values();

        LinearLayout row1 = makeRow(activity);
        LinearLayout row2 = makeRow(activity);
        for (int i = 0; i < allCats.length; i++) {
            FeedbackUploader.Category cat = allCats[i];
            TextView chip = makeCategoryChip(activity, cat.label);
            chipViews.add(chip);
            LinearLayout targetRow = i < 3 ? row1 : row2;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if ((i < 3 && i > 0) || (i >= 3 && i > 3)) {
                lp.setMarginStart(dp(activity, 6));
            }
            chip.setOnClickListener(v -> {
                selectedCategory[0] = cat;
                refreshCategoryChips(activity, chipViews, allCats, selectedCategory[0], palette);
            });
            targetRow.addView(chip, lp);
        }
        // Keep second row balanced with an invisible spacer for the 3rd slot
        View spacer = new View(dialogs.context());
        LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(0, 1, 1f);
        spacerLp.setMarginStart(dp(activity, 6));
        row2.addView(spacer, spacerLp);

        refreshCategoryChips(activity, chipViews, allCats, selectedCategory[0], palette);
        addWithTopMargin(body, row1, dp(activity, 8));
        addWithTopMargin(body, row2, dp(activity, 6));

        TextView descLabel = makeText(activity, "问题描述", 13.5f, palette.ink(), true);
        addWithTopMargin(body, descLabel, dp(activity, 14));

        EditText summaryInput = new EditText(dialogs.context());
        dialogs.styleInput(summaryInput);
        summaryInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        summaryInput.setSingleLine(false);
        summaryInput.setMinLines(3);
        summaryInput.setMaxLines(6);
        summaryInput.setGravity(Gravity.TOP | Gravity.START);
        summaryInput.setHint("请描述遇到的现象、车型或复现步骤（至少 4 个字）");
        if (initialSummary != null && !initialSummary.isEmpty()) {
            summaryInput.setText(initialSummary);
            summaryInput.setSelection(summaryInput.getText().length());
        }
        addWithTopMargin(body, summaryInput, dp(activity, 6));

        EditText contactInput = new EditText(dialogs.context());
        dialogs.styleInput(contactInput);
        contactInput.setSingleLine(true);
        contactInput.setHint("联系方式（选填：微信 / QQ / 邮箱，仅开发者可见）");
        addWithTopMargin(body, contactInput, dp(activity, 10));

        LinearLayout diagRow = makeRow(activity);
        diagRow.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox attachDiagCheck = makeCheckBox(activity, "附带脱敏运行诊断包 (.txt)", true, palette);
        diagRow.addView(attachDiagCheck, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView previewBtn = makeText(activity, "预览", 13f, palette.accent(), true);
        previewBtn.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 4), dp(activity, 8));
        previewBtn.setOnClickListener(v -> showDiagnosticsPreview(activity, app, dialogs));
        diagRow.addView(previewBtn);
        addWithTopMargin(body, diagRow, dp(activity, 10));

        String snapJson = availableSnapshotJson == null ? "" : availableSnapshotJson.trim();
        CheckBox attachSnapCheck = null;
        if (!snapJson.isEmpty()) {
            int snapKb = Math.max(1, (snapJson.length() + 1023) / 1024);
            attachSnapCheck = makeCheckBox(
                    activity,
                    "附带小组件适配结构快照 (.pccsnap.json · 约 " + snapKb + " KB)",
                    precheckSnapshot,
                    palette);
            addWithTopMargin(body, attachSnapCheck, dp(activity, 2));
        }

        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = dialogs.builder()
                .setTitle("意见反馈与日志上报")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("提交反馈", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, scroll);

        final CheckBox finalSnapCheck = attachSnapCheck;
        Button submitBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Button cancelBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (submitBtn != null) {
            submitBtn.setOnClickListener(v -> {
                String rawSummary = summaryInput.getText() == null
                        ? "" : summaryInput.getText().toString();
                String validationError = FeedbackUploader.validateSummary(rawSummary);
                if (!validationError.isEmpty()) {
                    Toast.makeText(activity, validationError, Toast.LENGTH_SHORT).show();
                    return;
                }
                long nowMs = System.currentTimeMillis();
                String rateError = FeedbackUploader.checkLocalRateLimit(activity, nowMs);
                if (!rateError.isEmpty()) {
                    Toast.makeText(activity, rateError, Toast.LENGTH_LONG).show();
                    return;
                }

                String rawContact = contactInput.getText() == null
                        ? "" : contactInput.getText().toString();
                boolean withDiag = attachDiagCheck.isChecked();
                boolean withSnap = finalSnapCheck != null && finalSnapCheck.isChecked();

                FeedbackUploader.Payload payload = FeedbackUploader.buildFromApp(
                        app,
                        selectedCategory[0],
                        rawSummary,
                        rawContact,
                        withDiag,
                        withSnap ? snapJson : "");

                setFormEnabled(false, submitBtn, cancelBtn, summaryInput, contactInput,
                        attachDiagCheck, finalSnapCheck, chipViews);
                submitBtn.setText("正在加密上传…");

                Thread worker = new Thread(() -> {
                    FeedbackUploader.SubmitResult res = FeedbackUploader.submit(payload);
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        dialog.dismiss();
                        if (res.success()) {
                            FeedbackUploader.recordLocalSubmission(activity, System.currentTimeMillis());
                            if (app != null) {
                                app.note("意见反馈已提交", "反馈单号 " + res.feedbackId(), false);
                            }
                            showSuccessReceipt(activity, dialogs, res.feedbackId());
                        } else {
                            String fallbackText = FeedbackUploader.formatClipboardFallback(
                                    payload, res.message());
                            copyToClipboard(activity, "口袋车控问题反馈", fallbackText);
                            showOfflineFallbackDialog(activity, dialogs, res.message());
                        }
                    });
                }, "pcc-feedback-upload");
                worker.setDaemon(true);
                worker.start();
            });
        }
    }

    private static void showDiagnosticsPreview(Activity activity, GarageApp app, ThemeDialogs dialogs) {
        String text = app == null ? "" : app.exportDiagnostics();
        ScrollView scroll = new ScrollView(dialogs.context());
        TextView view = makeText(activity, text.isEmpty() ? "暂无诊断记录" : text,
                12f, dialogs.palette().muted(), false);
        view.setTypeface(Typeface.MONOSPACE);
        view.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 12));
        view.setTextIsSelectable(true);
        scroll.addView(view);
        AlertDialog preview = dialogs.builder()
                .setTitle("脱敏运行诊断包预览")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
        ThemeDialogs.bindRotaryScroll(preview, scroll);
    }

    private static void showSuccessReceipt(Activity activity, ThemeDialogs dialogs, String feedbackId) {
        String idText = feedbackId == null || feedbackId.isEmpty() ? "已登记" : feedbackId;
        dialogs.builder()
                .setTitle("反馈提交成功")
                .setMessage("您的反馈与脱敏日志已同步至开发者看板。\n\n反馈单号：" + idText
                        + "\n\n如需在微信/QQ 交流群跟进进度，直接发送该反馈单号即可快速定位。")
                .setNegativeButton("完成", null)
                .setPositiveButton("复制单号", (d, w) -> {
                    copyToClipboard(activity, "口袋车控反馈单号", idText);
                    Toast.makeText(activity, "已复制反馈单号 " + idText, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static void showOfflineFallbackDialog(Activity activity, ThemeDialogs dialogs, String reason) {
        dialogs.builder()
                .setTitle("已自动备份至剪贴板")
                .setMessage("当前在线反馈通道暂未连通（" + reason + "）。\n\n"
                        + "系统已将您刚刚填写的问题描述与脱敏诊断包完整复制到手机剪贴板，"
                        + "您可以直接在微信/QQ 交流群长按粘贴发送，无需重新输入。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private static void copyToClipboard(Activity activity, String label, String text) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private static void setFormEnabled(boolean enabled,
                                       Button submitBtn,
                                       Button cancelBtn,
                                       EditText summaryInput,
                                       EditText contactInput,
                                       CheckBox diagCheck,
                                       CheckBox snapCheck,
                                       List<TextView> chips) {
        submitBtn.setEnabled(enabled);
        if (cancelBtn != null) cancelBtn.setEnabled(enabled);
        summaryInput.setEnabled(enabled);
        contactInput.setEnabled(enabled);
        diagCheck.setEnabled(enabled);
        if (snapCheck != null) snapCheck.setEnabled(enabled);
        for (TextView chip : chips) chip.setEnabled(enabled);
    }

    private static TextView makeCategoryChip(Activity activity, String label) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setTextSize(12.5f);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(activity, 36));
        chip.setPadding(dp(activity, 8), dp(activity, 7), dp(activity, 8), dp(activity, 7));
        return chip;
    }

    private static void refreshCategoryChips(Activity activity,
                                             List<TextView> chipViews,
                                             FeedbackUploader.Category[] all,
                                             FeedbackUploader.Category active,
                                             ThemeStyles.Palette palette) {
        for (int i = 0; i < chipViews.size(); i++) {
            TextView chip = chipViews.get(i);
            boolean selected = all[i] == active;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(activity, 10));
            if (selected) {
                bg.setColor(palette.accent());
                int textInk = palette == ThemeStyles.DAY ? Color.WHITE : palette.background();
                chip.setTextColor(textInk);
                chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            } else {
                bg.setColor(palette.control());
                bg.setStroke(dp(activity, 1), palette.border());
                chip.setTextColor(palette.ink());
                chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            }
            chip.setBackground(bg);
        }
    }

    private static CheckBox makeCheckBox(Activity activity,
                                         String text,
                                         boolean checked,
                                         ThemeStyles.Palette palette) {
        CheckBox box = new CheckBox(activity);
        box.setText(text);
        box.setTextSize(13.5f);
        box.setChecked(checked);
        box.setTextColor(palette.ink());
        box.setMinHeight(dp(activity, 42));
        box.setButtonTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{palette.accent(), palette.muted()}));
        return box;
    }

    private static TextView makeText(Activity activity, String value, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(activity);
        tv.setText(value);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private static LinearLayout makeRow(Activity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private static void addWithTopMargin(LinearLayout parent, View child, int topPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topPx;
        parent.addView(child, lp);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
