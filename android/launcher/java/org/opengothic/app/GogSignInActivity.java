package org.opengothic.app;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import org.opengothic.launcher.R;

/**
 * Signs into GOG using GOG's OAuth2 web flow inside a WebView (handling 2FA and CAPTCHA natively),
 * intercepts the authorization code, exchanges it for a refresh token, and loads the user's library.
 */
public final class GogSignInActivity extends AppCompatActivity {
    private WebView web;
    private ProgressBar progress;
    private TextView status;
    private volatile boolean handled;
    private GogSession activeSession;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.og_ground));
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Math.round(12 * d);
        bar.setPadding(pad, Math.round(6 * d), pad, Math.round(6 * d));

        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.og_ic_back);
        back.setBackgroundResource(R.drawable.og_button_plain);
        back.setContentDescription(getString(R.string.og_back));
        back.setOnClickListener(v -> finish());
        int btn = Math.round(44 * d);
        bar.addView(back, new LinearLayout.LayoutParams(btn, btn));

        TextView title = new TextView(this);
        title.setText(R.string.og_sign_in_gog);
        title.setTextSize(17);
        title.setTextColor(ContextCompat.getColor(this, R.color.og_text));
        title.setTypeface(ResourcesCompat.getFont(this, R.font.og_plex_semibold));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMarginStart(Math.round(8 * d));
        bar.addView(title, titleLp);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setVisibility(View.VISIBLE);
        bar.addView(progress, new LinearLayout.LayoutParams(Math.round(24 * d), Math.round(24 * d)));

        root.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextColor(ContextCompat.getColor(this, R.color.og_muted));
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setPadding(Math.round(24 * d), Math.round(24 * d), Math.round(24 * d), Math.round(24 * d));
        status.setVisibility(View.GONE);
        root.addView(status, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return checkRedirect(request.getUrl());
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                progress.setVisibility(View.VISIBLE);
                if (url != null) checkRedirect(Uri.parse(url));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!handled) progress.setVisibility(View.GONE);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        web.loadUrl(GogSession.AUTH_URL);
    }

    private boolean checkRedirect(Uri uri) {
        if (uri == null || handled) return false;
        String path = uri.getPath();
        if (path == null || !path.contains("on_login_success")) return false;
        String code = uri.getQueryParameter("code");
        if (code == null || code.isEmpty()) return false;
        handled = true;
        web.stopLoading();
        web.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        status.setText(R.string.og_gog_signing_in);
        status.setTextColor(ContextCompat.getColor(this, R.color.og_muted));
        status.setVisibility(View.VISIBLE);
        exchange(code);
        return true;
    }

    private void exchange(final String code) {
        final GogStore store = new GogStore(getApplicationContext());
        new Thread(() -> {
            GogSession session = new GogSession();
            activeSession = session;
            try {
                session.signInWithCode(code, store);
                session.readLibrary(store);
                runOnUiThread(() -> {
                    CookieManager.getInstance().removeAllCookies(null);
                    setResult(RESULT_OK);
                    finish();
                });
            } catch (GogSession.Failure e) {
                runOnUiThread(() -> {
                    handled = false;
                    progress.setVisibility(View.GONE);
                    status.setText(e.getMessage());
                    status.setTextColor(ContextCompat.getColor(this, R.color.og_error));
                    web.setVisibility(View.VISIBLE);
                    web.loadUrl(GogSession.AUTH_URL);
                });
            } finally {
                activeSession = null;
            }
        }, "gog-sign-in").start();
    }

    @Override
    protected void onDestroy() {
        GogSession s = activeSession;
        if (s != null) s.cancel();
        if (web != null) {
            web.stopLoading();
            web.destroy();
        }
        super.onDestroy();
    }
}
