package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Offline-bundled legal notices, developer metadata, and MIUIX-aligned dialog viewers
 * for the User Agreement, Privacy Policy, and Third-Party SDK Declarations.
 */
final class LegalDocuments {
    static final String VERSION = "v1.0";
    static final String EFFECTIVE_DATE = "2026-12-23";
    static final String DEVELOPER = "其乐无穷啊";
    static final String CONTACT_EMAIL = "zjs215@qq.com";

    static final String TERMS_URL = "https://otrong.com/terms";
    static final String PRIVACY_URL = "https://otrong.com/privacy";
    static final String SDK_URL = "https://otrong.com/sdk";

    enum Document {
        TERMS("用户协议", "非官方开源工具声明与控车安全提示", "legal/terms.md", TERMS_URL),
        PRIVACY("隐私协议", "默认本地存储、权限用途与脱敏规则", "legal/privacy.md", PRIVACY_URL),
        SDK("第三方 SDK 清单", "小米 Wearable SDK、安装组件与反馈服务说明", "legal/sdk.md", SDK_URL);

        final String title;
        final String subtitle;
        final String assetPath;
        final String webUrl;

        Document(String title, String subtitle, String assetPath, String webUrl) {
            this.title = title;
            this.subtitle = subtitle;
            this.assetPath = assetPath;
            this.webUrl = webUrl;
        }
    }

    private LegalDocuments() {}

    static String metadataLine() {
        return "开发者：" + DEVELOPER + " · " + VERSION + " · 生效日期 " + EFFECTIVE_DATE;
    }

    static String readAssetText(Activity activity, Document doc) {
        if (activity == null || doc == null) return "";
        try (InputStream in = activity.getAssets().open(doc.assetPath);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return doc.title + "\n\n" + metadataLine()
                    + "\n联系邮箱：" + CONTACT_EMAIL
                    + "\n\n无法读取本地摘要，请点击下方按钮在浏览器查看最新全文：\n" + doc.webUrl;
        }
    }

    static void show(Activity activity, ThemeDialogs dialogs, Document doc) {
        if (activity == null || dialogs == null || doc == null) return;
        float density = activity.getResources().getDisplayMetrics().density;
        int padH = Math.round(18 * density);
        int padV = Math.round(10 * density);

        ScrollView scroll = new ScrollView(dialogs.context());
        TextView body = new TextView(dialogs.context());
        body.setText(readAssetText(activity, doc));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        body.setLineSpacing(Math.round(4 * density), 1f);
        body.setTextColor(PhoneUiKit.INK);
        body.setTextIsSelectable(true);
        body.setPadding(padH, padV, padH, padV);
        scroll.addView(body);

        dialogs.builder()
                .setTitle(doc.title)
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton("在浏览器查看全文", (d, w) -> openUrl(activity, doc.webUrl))
                .show();
    }

    static View buildMergedFreeNoticeView(Activity activity, ThemeDialogs dialogs) {
        float density = activity.getResources().getDisplayMetrics().density;
        int padH = Math.round(20 * density);
        int padTop = Math.round(6 * density);
        int padBottom = Math.round(4 * density);

        LinearLayout container = new LinearLayout(dialogs.context());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padTop, padH, padBottom);

        TextView message = new TextView(dialogs.context());
        message.setText(AppNotices.FREE_NOTICE_MESSAGE);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        message.setLineSpacing(Math.round(3 * density), 1f);
        message.setTextColor(PhoneUiKit.INK);
        container.addView(message);

        TextView legalLinks = new TextView(dialogs.context());
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("继续使用即表示您已阅读并了解 ");
        appendDocLink(sb, "《用户协议》", activity, dialogs, Document.TERMS);
        sb.append("、");
        appendDocLink(sb, "《隐私协议》", activity, dialogs, Document.PRIVACY);
        sb.append(" 与 ");
        appendDocLink(sb, "《第三方 SDK 清单》", activity, dialogs, Document.SDK);
        sb.append("。\n").append(metadataLine()).append(" · 联系 ").append(CONTACT_EMAIL);

        legalLinks.setText(sb);
        legalLinks.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        legalLinks.setLineSpacing(Math.round(3 * density), 1f);
        legalLinks.setTextColor(PhoneUiKit.MUTED);
        legalLinks.setLinkTextColor(PhoneUiKit.ACCENT);
        legalLinks.setMovementMethod(LinkMovementMethod.getInstance());
        legalLinks.setHighlightColor(0x00000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(12 * density);
        container.addView(legalLinks, lp);

        return container;
    }

    static TextView buildCompactPrivacyLink(Activity activity, ThemeDialogs dialogs) {
        TextView view = new TextView(dialogs.context());
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("提交前请确认已了解 ");
        appendDocLink(sb, "《隐私协议》", activity, dialogs, Document.PRIVACY);
        sb.append("（本地自动脱敏，仅用于排查问题）");
        view.setText(sb);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        view.setTextColor(PhoneUiKit.MUTED);
        view.setLinkTextColor(PhoneUiKit.ACCENT);
        view.setMovementMethod(LinkMovementMethod.getInstance());
        view.setHighlightColor(0x00000000);
        return view;
    }

    private static void appendDocLink(SpannableStringBuilder sb, String label,
                                      Activity activity, ThemeDialogs dialogs, Document doc) {
        int start = sb.length();
        sb.append(label);
        sb.setSpan(new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                show(activity, dialogs, doc);
            }
        }, start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static void openUrl(Activity activity, String url) {
        if (activity == null || url == null || url.isEmpty()) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "未找到可用的浏览器，请手动访问 " + url, Toast.LENGTH_LONG).show();
        }
    }
}
