package community.smarthometv.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Separate QA-only intent handler for a fresh AVD with no installed TV browser. */
public final class Approval extends Activity {
    private static HttpURLConnection connect(URL url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) url.openConnection(java.net.Proxy.NO_PROXY);
        c.setConnectTimeout(5000);
        c.setReadTimeout(5000);
        c.setInstanceFollowRedirects(false);
        return c;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Button button = new Button(this);
        button.setText("Approve synthetic household");
        button.setAllCaps(false);
        setContentView(button);
        button.requestFocus();
        button.setOnClickListener(v -> {
            button.setEnabled(false);
            new Thread(() -> {
                try {
                    approve(new URL(getIntent().getDataString()));
                    runOnUiThread(this::finish);
                } catch (Exception e) {
                    runOnUiThread(() -> button.setText("Synthetic approval failed"));
                }
            }).start();
        });
    }
    private void approve(URL url) throws Exception {
        if (!url.getProtocol().equals("http") || !url.getAuthority().equals("10.0.2.2:18123")
                || !url.getPath().equals("/auth/authorize")) throw new IllegalArgumentException();
        HttpURLConnection form = connect(url);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (InputStream in = form.getInputStream()) {
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (body.size() + n > 8192) throw new IllegalArgumentException();
                body.write(buf, 0, n);
            }
        } finally { form.disconnect(); }
        Matcher nonce = Pattern.compile("name=\"nonce\" value=\"([A-Za-z0-9_-]+)\"").matcher(body.toString("UTF-8"));
        if (!nonce.find()) throw new IllegalStateException();
        HttpURLConnection post = connect(url);
        URL callback;
        try {
            post.setRequestMethod("POST");
            post.setDoOutput(true);
            post.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
            try (java.io.OutputStream out = post.getOutputStream()) {
                out.write(("nonce="+nonce.group(1)).getBytes(StandardCharsets.US_ASCII));
            }
            if (post.getResponseCode() != 302) throw new IllegalStateException();
            callback = new URL(post.getHeaderField("Location"));
        } finally { post.disconnect(); }
        if (!callback.getProtocol().equals("http") || !callback.getAuthority().equals("127.0.0.1:38745")
                || !callback.getPath().equals("/callback")) throw new IllegalArgumentException();
        HttpURLConnection completed = connect(callback);
        try {
            if (completed.getResponseCode() != 200) throw new IllegalStateException();
        } finally { completed.disconnect(); }
    }
}
