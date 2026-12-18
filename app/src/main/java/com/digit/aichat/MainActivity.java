package com.digit.aichat;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.util.Base64;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "api_keys";
    private static final String GROQ_KEY = "groq_api_key";
    private static final String GEMINI_KEY = "gemini_api_key";
    private static final String GITHUB_KEY = "github_api_key";
    private static final String CHAT_HISTORY = "chat_history";
    private static final String ACTIVE_CHAT = "active_chat_id";
    private static final String CUSTOM_MODEL = "custom_model_id";
    private static final String SELECTED_MODEL = "selected_model";
    private static final int EXPORT_PERMISSION_REQUEST = 41;
    private static final int ATTACH_FILE_REQUEST = 42;
    private static final int MAX_ATTACHMENT_CHARS = 15000;

    private final List<String> modelIds = new ArrayList<>();
    private final List<String> modelLabels = new ArrayList<>();
    private final List<ChatMessage> messages = new ArrayList<>();
    private final List<ChatSession> savedChats = new ArrayList<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private SharedPreferences preferences;
    private Spinner modelSpinner;
    private Button sendButton;
    private EditText messageInput;
    private TextView chatText;
    private TextView attachedFileName;
    private ScrollView chatScroll;
    private View topBar;
    private View bottomBar;
    private ImageButton fullScreenButton;
    private boolean controlsHidden;
    private int conversationId;
    private String currentChatId = UUID.randomUUID().toString();
    private String attachmentContent = "";
    private String attachmentName = "";
    private String attachmentBase64 = "";
    private String attachmentMimeType = "";
    private String pendingExportFileName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(R.layout.activity_main);

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        modelSpinner = findViewById(R.id.modelSpinner);
        sendButton = findViewById(R.id.sendButton);
        messageInput = findViewById(R.id.messageInput);
        chatText = findViewById(R.id.chatText);
        attachedFileName = findViewById(R.id.attachedFileName);
        chatScroll = findViewById(R.id.chatScroll);
        topBar = findViewById(R.id.topBar);
        bottomBar = findViewById(R.id.bottomBar);
        fullScreenButton = findViewById(R.id.fullScreenButton);

        initDefaultModels();
        refreshSpinnerAdapter();
        int savedIdx = preferences.getInt(SELECTED_MODEL, 0);
        if (savedIdx >= 0 && savedIdx < modelIds.size()) {
            modelSpinner.setSelection(savedIdx, false);
        }
        updateWatermarkBackground();

        modelSpinner.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                showModelSelectionDialog();
            }
            return true;
        });

        findViewById(R.id.keysButton).setOnClickListener(v -> showApiKeyDialog());
        findViewById(R.id.newButton).setOnClickListener(v -> startNewConversation());
        findViewById(R.id.chatsButton).setOnClickListener(v -> showSavedChats());
        findViewById(R.id.copyButton).setOnClickListener(v -> copyLastReply());
        findViewById(R.id.exportButton).setOnClickListener(v -> promptExportFileName());
        findViewById(R.id.attachButton).setOnClickListener(v -> chooseAttachment());
                sendButton.setOnClickListener(v -> sendMessage());
        fullScreenButton.setOnClickListener(v -> toggleControls());
        messageInput.setOnEditorActionListener((tv, actionId, event) -> {
            sendMessage();
            return true;
        });

        restoreConversation();
        fetchLiveModelsSilently();
    }

    private void initDefaultModels() {
        
        modelIds.clear();
        modelLabels.clear();
        addModel("groq:openai/gpt-oss-120b", "⚡ Groq · GPT OSS 120B (قوي)");
        addModel("groq:openai/gpt-oss-20b", "⚡ Groq · GPT OSS 20B (سريع)");
        addModel("groq:qwen/qwen3.8-27b", "⚡ Groq · Qwen 3.8 27B");
        addModel("gemini:gemini-3.5-flash-lite", "✨ Gemini 3.5 Flash Lite (صور/فيديو)");
        addModel("gemini:gemini-3.8-flash", "✨ Gemini 3.8 Flash (تحليل عميق)");
        addModel("gh:deepseek/DeepSeek-R1", "🐋 GitHub · DeepSeek R1");
        addModel("gh:openai/gpt-4o", "🤖 GitHub · GPT-4o");
        addModel("gh:openai/gpt-4o-mini", "🤖 GitHub · GPT-4o Mini");
        addModel("custom", "⚙️ نموذج مخصص (Custom ID)");
    }

    private void addModel(String id, String label) {
        if (!modelIds.contains(id)) {
            int customIdx = modelIds.indexOf("custom");
            if (customIdx >= 0) {
                modelIds.add(customIdx, id);
                modelLabels.add(customIdx, label);
            } else {
                modelIds.add(id);
                modelLabels.add(label);
            }
        }
    }

    private void refreshSpinnerAdapter() {
        try {
            int current = modelSpinner.getSelectedItemPosition();
            if (current < 0) current = preferences.getInt(SELECTED_MODEL, 0);

            ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, modelLabels) {
                @NonNull
                @Override
                public View getView(int position, View convertView, @NonNull android.view.ViewGroup parent) {
                    TextView tv = (TextView) super.getView(position, convertView, parent);
                    tv.setTextColor(Color.parseColor("#FFD54F"));
                    tv.setTextSize(13f);
                    return tv;
                }

                @Override
                public View getDropDownView(int position, View convertView, @NonNull android.view.ViewGroup parent) {
                    TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                    tv.setTextColor(Color.WHITE);
                    tv.setBackgroundColor(Color.parseColor("#111111"));
                    tv.setPadding(24, 24, 24, 24);
                    return tv;
                }
            };
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            modelSpinner.setAdapter(adapter);
            if (current >= 0 && current < modelLabels.size()) {
                modelSpinner.setSelection(current, false);
            }
            updateWatermarkBackground();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void showModelSelectionDialog() {
        if (modelLabels.isEmpty()) return;
        int current = preferences.getInt(SELECTED_MODEL, 0);

        ArrayAdapter<String> dialogAdapter = new ArrayAdapter<String>(this, android.R.layout.select_dialog_singlechoice, modelLabels) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(14f);
                tv.setBackgroundColor(Color.parseColor("#111111"));
                return tv;
            }
        };

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("اختر النموذج")
                .setSingleChoiceItems(dialogAdapter, current, (d, which) -> {
                    preferences.edit().putInt(SELECTED_MODEL, which).apply();
                    modelSpinner.setSelection(which, false);
                    updateWatermarkBackground();
                    d.dismiss();
                })
                .setNeutralButton("🔄 تحديث النماذج", (d, w) -> {
                    Toast.makeText(this, "جاري تحديث قائمة النماذج...", Toast.LENGTH_SHORT).show();
                    fetchLiveModelsSilently();
                })
                .setNegativeButton("إغلاق", null)
                .create();

        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(Color.parseColor("#FFD54F"));
        });
        dialog.show();
    }

    private void updateWatermarkBackground() {
        if (chatScroll == null) return;
        String raw = getSelectedModelRaw().toLowerCase(Locale.US);
        final String type;
        if (raw.startsWith("gemini:") || raw.contains("gemini")) {
            type = "gemini";
        } else if (raw.startsWith("gh:") || raw.contains("deepseek") || raw.contains("gpt-4o")) {
            type = "deepseek";
        } else {
            type = "groq";
        }

        chatScroll.setBackground(new Drawable() {
            @Override
            public void draw(@NonNull Canvas canvas) {
                canvas.drawColor(Color.BLACK);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(Color.WHITE);
                p.setAlpha(18);
                p.setStyle(Paint.Style.FILL);

                int w = getBounds().width();
                int h = getBounds().height();
                float size = Math.min(w, h) * 0.48f;
                float cx = w / 2f;
                float cy = h / 2f;
                float half = size / 2f;

                Path path = new Path();
                if ("gemini".equals(type)) {
                    path.moveTo(cx, cy - half);
                    path.quadTo(cx, cy, cx + half, cy);
                    path.quadTo(cx, cy, cx, cy + half);
                    path.quadTo(cx, cy, cx - half, cy);
                    path.quadTo(cx, cy, cx, cy - half);
                    path.close();
                    canvas.drawPath(path, p);
                } else if ("deepseek".equals(type)) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(size * 0.08f);
                    canvas.drawCircle(cx, cy, half * 0.75f, p);
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx, cy, half * 0.25f, p);
                } else {
                    path.moveTo(cx + half * 0.1f, cy - half);
                    path.lineTo(cx - half * 0.65f, cy + half * 0.1f);
                    path.lineTo(cx - half * 0.05f, cy + half * 0.1f);
                    path.lineTo(cx - half * 0.15f, cy + half);
                    path.lineTo(cx + half * 0.65f, cy - half * 0.1f);
                    path.lineTo(cx + half * 0.05f, cy - half * 0.1f);
                    path.close();
                    canvas.drawPath(path, p);
                }
            }

            @Override
            public void setAlpha(int alpha) {}

            @Override
            public void setColorFilter(@Nullable ColorFilter colorFilter) {}

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        });
    }
                private void fetchLiveModelsSilently() {
        String groqKey = preferences.getString(GROQ_KEY, "").trim();
        if (!groqKey.isEmpty()) {
            executor.execute(() -> {
                try {
                    String groqModelsUrl = "https" + "://api." + "groq" + ".com/openai/v1/models";
                    HttpURLConnection conn = (HttpURLConnection) new URL(groqModelsUrl).openConnection();
                    conn.setRequestProperty("Authorization", "Bearer " + groqKey);
                    conn.setConnectTimeout(10000);
                    if (conn.getResponseCode() == 200) {
                        JSONObject res = new JSONObject(readStream(conn.getInputStream()));
                        JSONArray data = res.optJSONArray("data");
                        if (data != null) {
                            List<String> fetchedIds = new ArrayList<>();
                            for (int i = 0; i < data.length(); i++) {
                                String id = data.getJSONObject(i).optString("id");
                                if (!id.isEmpty() && !id.contains("whisper") && !id.contains("guard") && !id.contains("tts")) {
                                    fetchedIds.add(id);
                                }
                            }
                            runOnUiThread(() -> {
                                for (String id : fetchedIds) {
                                    addModel("groq:" + id, "⚡ Groq · " + id);
                                }
                                refreshSpinnerAdapter();
                            });
                        }
                    }
                    conn.disconnect();
                } catch (Exception ignored) {}
            });
        }

        String geminiKey = preferences.getString(GEMINI_KEY, "").trim();
        if (!geminiKey.isEmpty()) {
            executor.execute(() -> {
                try {
                    String encodedKey = URLEncoder.encode(geminiKey, StandardCharsets.UTF_8.name());
                    String geminiModelsUrl = "https" + "://generativelanguage." + "googleapis" + ".com/v1beta/models?key=" + encodedKey;
                    HttpURLConnection conn = (HttpURLConnection) new URL(geminiModelsUrl).openConnection();
                    conn.setConnectTimeout(10000);
                    if (conn.getResponseCode() == 200) {
                        JSONObject res = new JSONObject(readStream(conn.getInputStream()));
                        JSONArray models = res.optJSONArray("models");
                        if (models != null) {
                            List<String> fetchedIds = new ArrayList<>();
                            for (int i = 0; i < models.length(); i++) {
                                JSONObject m = models.getJSONObject(i);
                                String name = m.optString("name").replace("models/", "");
                                String methods = m.optString("supportedGenerationMethods");
                                if (!name.isEmpty() && methods.contains("generateContent") && name.contains("gemini")) {
                                    fetchedIds.add(name);
                                }
                            }
                            runOnUiThread(() -> {
                                for (String id : fetchedIds) {
                                    addModel("gemini:" + id, "✨ Gemini · " + id);
                                }
                                refreshSpinnerAdapter();
                            });
                        }
                    }
                    conn.disconnect();
                } catch (Exception ignored) {}
            });
        }

        String ghKey = preferences.getString(GITHUB_KEY, "").trim();
        if (!ghKey.isEmpty()) {
            executor.execute(() -> {
                try {
                    String ghModelsUrl = "https" + "://models." + "github" + ".ai/catalog/models";
                    HttpURLConnection conn = (HttpURLConnection) new URL(ghModelsUrl).openConnection();
                    conn.setRequestProperty("Authorization", "Bearer " + ghKey);
                    conn.setConnectTimeout(10000);
                    if (conn.getResponseCode() == 200) {
                        String rawResp = readStream(conn.getInputStream()).trim();
                        JSONArray data = rawResp.startsWith("[") ? new JSONArray(rawResp) : new JSONObject(rawResp).optJSONArray("data");
                        if (data != null) {
                            List<String> fetchedIds = new ArrayList<>();
                            for (int i = 0; i < data.length(); i++) {
                                JSONObject obj = data.getJSONObject(i);
                                String id = obj.optString("id", obj.optString("name"));
                                if (!id.isEmpty() && !id.toLowerCase(Locale.US).contains("embed")) {
                                    fetchedIds.add(id);
                                }
                            }
                            runOnUiThread(() -> {
                                for (String id : fetchedIds) {
                                    addModel("gh:" + id, "🐋 GitHub · " + id);
                                }
                                refreshSpinnerAdapter();
                            });
                        }
                    }
                    conn.disconnect();
                } catch (Exception ignored) {}
            });
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void chooseAttachment() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        String[] mimes = new String[5];
        mimes[0] = "image/*";
        mimes[1] = "video/*";
        mimes[2] = "text/*";
        mimes[3] = "application/pdf";
        mimes[4] = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        intent.putExtra(Intent.EXTRA_MIME_TYPES, mimes);
        startActivityForResult(intent, ATTACH_FILE_REQUEST);
    }
            @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != ATTACH_FILE_REQUEST || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        executor.execute(() -> {
            try {
                String name = getDisplayName(uri);
                String mime = getContentResolver().getType(uri);
                if (mime == null) mime = "";
                if (mime.startsWith("image/")) {
                    String b64 = encodeCompressedImage(uri);
                    runOnUiThread(() -> {
                        attachmentName = name;
                        attachmentBase64 = b64;
                        attachmentMimeType = "image/jpeg";
                        attachmentContent = "";
                        attachedFileName.setText("🖼️ صورة مرفقة: " + name);
                        attachedFileName.setVisibility(View.VISIBLE);
                    });
                } else if (mime.startsWith("video/")) {
                    String b64 = encodeSmallMedia(uri, 8 * 1024 * 1024);
                    String finalMime = mime;
                    runOnUiThread(() -> {
                        attachmentName = name;
                        attachmentBase64 = b64;
                        attachmentMimeType = finalMime;
                        attachmentContent = "";
                        attachedFileName.setText("🎬 فيديو مرفق: " + name);
                        attachedFileName.setVisibility(View.VISIBLE);
                    });
                } else {
                    String content = readAttachment(uri, name);
                    runOnUiThread(() -> {
                        attachmentName = name;
                        attachmentContent = content;
                        attachmentBase64 = "";
                        attachmentMimeType = "";
                        attachedFileName.setText("📎 ملف مرفق: " + name);
                        attachedFileName.setVisibility(View.VISIBLE);
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "تعذر قراءة المرفق: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private String encodeCompressedImage(Uri uri) throws IOException {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            Bitmap bmp = BitmapFactory.decodeStream(is);
            if (bmp == null) throw new IOException("صورة غير صالحة");
            int maxDim = 1024;
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (w > maxDim || h > maxDim) {
                float scale = Math.min((float) maxDim / w, (float) maxDim / h);
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.round(w * scale), Math.round(h * scale), true);
                bmp.recycle();
                bmp = scaled;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out);
            bmp.recycle();
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        }
    }

    private String encodeSmallMedia(Uri uri, int maxBytes) throws IOException {
        try (InputStream is = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (is == null) throw new IOException("تعذر فتح الفيديو");
            byte[] buf = new byte[4096];
            int n, total = 0;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) throw new IOException("حجم الفيديو كبير جداً لرام الهاتف (الحد الأقصى 8 ميجا)");
                out.write(buf, 0, n);
            }
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        }
    }

    private String getDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (col >= 0) return cursor.getString(col);
            }
        }
        String path = uri.getLastPathSegment();
        return path == null ? "file" : path;
    }

    private String readAttachment(Uri uri, String name) throws IOException {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".pdf")) {
            try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r")) {
                if (pfd == null) throw new IOException("تعذر فتح ملف PDF");
                try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                    return "ملف PDF مكون من " + renderer.getPageCount() + " صفحة.";
                }
            }
        }
        if (lower.endsWith(".docx")) {
            try (InputStream input = getContentResolver().openInputStream(uri);
                 ZipInputStream zip = new ZipInputStream(input)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if ("word/document.xml".equals(entry.getName())) {
                        XmlPullParser parser = android.util.Xml.newPullParser();
                        parser.setInput(zip, StandardCharsets.UTF_8.name());
                        StringBuilder text = new StringBuilder();
                        int event;
                        while (text.length() < MAX_ATTACHMENT_CHARS && (event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                            if (event == XmlPullParser.TEXT) text.append(parser.getText());
                            else if (event == XmlPullParser.END_TAG && ("p".equals(parser.getName()) || "tr".equals(parser.getName()))) text.append('\n');
                        }
                        return text.toString();
                    }
                }
                throw new IOException("ملف الوورد فارغ");
            } catch (Exception e) {
                throw new IOException("خطأ في قراءة الوورد", e);
            }
        }
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("تعذر فتح الملف");
            InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[2048];
            int count;
            while (sb.length() < MAX_ATTACHMENT_CHARS && (count = reader.read(buf)) != -1) {
                sb.append(buf, 0, count);
            }
            return sb.toString();
        }
    }

    private void clearAttachment() {
        attachmentContent = "";
        attachmentName = "";
        attachmentBase64 = "";
        attachmentMimeType = "";
        attachedFileName.setText("");
        attachedFileName.setVisibility(View.GONE);
                            }
            

        
        fullScreenButton.setOnClickListener(v -> toggleControls());
        messageInput.setOnEditorActionListener((tv, actionId, event) -> {
            sendMessage();
            return true;
        });

        restoreConversation();
        fetchLiveModelsSilently();
    }
        private void sendMessage() {
        String prompt = messageInput.getText().toString().trim();
        String mediaB64 = attachmentBase64;
        String mediaMime = attachmentMimeType;
        String attachedLabel = attachmentName;

        if (!attachmentContent.isEmpty()) {
            String att = "محتوى الملف المرفق (" + attachmentName + "):\n" + attachmentContent;
            prompt = prompt.isEmpty() ? att : prompt + "\n\n" + att;
        }
        if (prompt.isEmpty() && mediaB64.isEmpty()) return;
        if (prompt.isEmpty()) prompt = "قم بتحليل هذا المرفق بالتفصيل باللغة العربية.";

        String rawModel = getSelectedModelRaw();
        if (rawModel.isEmpty()) {
            showApiKeyDialog();
            Toast.makeText(this, "أدخل معرف النموذج المخصص أولاً.", Toast.LENGTH_SHORT).show();
            return;
        }

        String provider = "groq";
        String modelId = rawModel;
        if (rawModel.startsWith("gemini:")) {
            provider = "gemini";
            modelId = rawModel.substring(7);
        } else if (rawModel.startsWith("gh:")) {
            provider = "gh";
            modelId = rawModel.substring(3);
        } else if (rawModel.startsWith("groq:")) {
            provider = "groq";
            modelId = rawModel.substring(5);
        } else if (rawModel.toLowerCase(Locale.US).startsWith("gemini-")) {
            provider = "gemini";
        } else if (rawModel.contains("/DeepSeek") || rawModel.startsWith("openai/gpt-4")) {
            provider = "gh";
        }

        String prefKey = "gemini".equals(provider) ? GEMINI_KEY
                : ("gh".equals(provider) ? GITHUB_KEY : GROQ_KEY);
        String apiKey = preferences.getString(prefKey, "").trim();
        if (apiKey.isEmpty()) {
            showApiKeyDialog();
            Toast.makeText(this, "أدخل مفتاح API المطلوب أولاً.", Toast.LENGTH_SHORT).show();
            return;
        }

        String displayPrompt = mediaB64.isEmpty() ? prompt : prompt + "\n[مرفق: " + attachedLabel + "]";
        messageInput.setText("");
        messages.add(new ChatMessage("user", displayPrompt, "user"));
        clearAttachment();
        renderConversation();
        saveCurrentChat();
        sendButton.setEnabled(false);

        int reqId = conversationId;
        List<ChatMessage> history = new ArrayList<>(messages);
        String finalProvider = provider;
        String finalModelId = modelId;
        String finalPrompt = prompt;

        executor.execute(() -> {
            try {
                String answer;
                if ("gemini".equals(finalProvider)) {
                    answer = callGemini(apiKey, finalModelId, history, finalPrompt, mediaB64, mediaMime);
                } else if ("gh".equals(finalProvider)) {
                    answer = callOpenAiCompatible("github", apiKey, finalModelId, history);
                } else {
                    answer = callOpenAiCompatible("groq", apiKey, finalModelId, history);
                }
                runOnUiThread(() -> {
                    if (reqId == conversationId) {
                        messages.add(new ChatMessage("assistant", answer, finalModelId));
                        renderConversation();
                        saveCurrentChat();
                        sendButton.setEnabled(true);
                        setControlsHidden(true);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (reqId == conversationId) {
                        messages.add(new ChatMessage("assistant", "⚠️ خطأ: " + e.getMessage(), finalModelId));
                        renderConversation();
                        sendButton.setEnabled(true);
                    }
                });
            }
        });
    }

    private String callOpenAiCompatible(String provider, String apiKey, String model, List<ChatMessage> history)
            throws IOException, JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray chatMessages = new JSONArray();
        for (ChatMessage msg : history) {
            JSONObject item = new JSONObject();
            item.put("role", msg.role);
            item.put("content", msg.content);
            chatMessages.put(item);
        }
        body.put("messages", chatMessages);

        String endpoint;
        if ("github".equals(provider)) {
            endpoint = "https" + "://models." + "github" + ".ai/inference/chat/completions";
        } else {
            endpoint = "https" + "://api." + "groq" + ".com/openai/v1/chat/completions";
        }

        JSONObject response = postJson(new URL(endpoint), apiKey, body.toString());
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new JSONException("لم يرد الخادم بأي إجابة.");
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        if (message == null || message.optString("content").trim().isEmpty()) {
            throw new JSONException("رد الخادم فارغ.");
        }
        return message.getString("content").trim();
    }

    private String callGemini(String apiKey, String model, List<ChatMessage> history,
                              String latestPrompt, String mediaB64, String mediaMime)
            throws IOException, JSONException {
        String encodedKey = URLEncoder.encode(apiKey, StandardCharsets.UTF_8.name());
        JSONObject body = new JSONObject();
        JSONArray contents = new JSONArray();
        for (int i = 0; i < history.size(); i++) {
            ChatMessage msg = history.get(i);
            JSONObject content = new JSONObject();
            content.put("role", "assistant".equals(msg.role) ? "model" : "user");
            JSONArray parts = new JSONArray();
            if (i == history.size() - 1 && "user".equals(msg.role) && !mediaB64.isEmpty()) {
                parts.put(new JSONObject().put("text", latestPrompt));
                JSONObject inlineData = new JSONObject();
                inlineData.put("mime_type", mediaMime);
                inlineData.put("data", mediaB64);
                parts.put(new JSONObject().put("inline_data", inlineData));
            } else {
                parts.put(new JSONObject().put("text", msg.content));
            }
            content.put("parts", parts);
            contents.put(content);
        }
        body.put("contents", contents);

        String geminiGenUrl = "https" + "://generativelanguage." + "googleapis" + ".com/v1beta/models/" + model + ":generateContent?key=" + encodedKey;
        URL url = new URL(geminiGenUrl);
        JSONObject response = postJson(url, null, body.toString());
        JSONArray candidates = response.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) throw new JSONException("لم يرد Gemini بأي نتيجة.");
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts == null) throw new JSONException("رد Gemini فارغ.");
        StringBuilder answer = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            String t = parts.getJSONObject(i).optString("text");
            if (!t.isEmpty()) {
                if (answer.length() > 0) answer.append('\n');
                answer.append(t);
            }
        }
        return answer.toString().trim();
        }
    private JSONObject postJson(URL url, String apiKey, String requestBody) throws IOException, JSONException {
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (apiKey != null) conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        try {
            byte[] body = requestBody.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body);
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
            String resp = readStream(stream);
            if (status < 200 || status >= 300) throw new IOException("خطأ (" + status + "): " + resp);
            return new JSONObject(resp);
        } finally {
            conn.disconnect();
        }
    }

    private String readStream(InputStream input) throws IOException {
        if (input == null) return "";
        try (InputStream s = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = s.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void showApiKeyDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(40, 24, 40, 0);

        String[] providers = new String[3];
        providers[0] = "Groq (gsk_...)";
        providers[1] = "Gemini (AIza...)";
        providers[2] = "GitHub Models (github_pat_...)";

        Spinner providerSpinner = new Spinner(this);
        ArrayAdapter<String> pAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, providers) {
            @NonNull
            @Override
            public View getView(int pos, View v, @NonNull android.view.ViewGroup p) {
                TextView tv = (TextView) super.getView(pos, v, p);
                tv.setTextColor(Color.parseColor("#FFD54F"));
                return tv;
            }

            @Override
            public View getDropDownView(int pos, View v, @NonNull android.view.ViewGroup p) {
                TextView tv = (TextView) super.getDropDownView(pos, v, p);
                tv.setTextColor(Color.WHITE);
                tv.setBackgroundColor(Color.parseColor("#111111"));
                return tv;
            }
        };
        pAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        providerSpinner.setAdapter(pAdapter);

        EditText keyInput = new EditText(this);
        keyInput.setSingleLine(true);
        keyInput.setHint("الصق مفتاح API هنا");
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setTextColor(Color.WHITE);
        keyInput.setHintTextColor(Color.LTGRAY);
        keyInput.setText(preferences.getString(GROQ_KEY, ""));

        EditText customModelInput = new EditText(this);
        customModelInput.setSingleLine(true);
        customModelInput.setHint("نموذج مخصص اختياري (مثل gh:deepseek/DeepSeek-R1)");
        customModelInput.setInputType(InputType.TYPE_CLASS_TEXT);
        customModelInput.setTextColor(Color.WHITE);
        customModelInput.setHintTextColor(Color.LTGRAY);
        customModelInput.setText(preferences.getString(CUSTOM_MODEL, ""));

        providerSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                String k = pos == 0 ? GROQ_KEY : (pos == 1 ? GEMINI_KEY : GITHUB_KEY);
                keyInput.setText(preferences.getString(k, ""));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        form.addView(providerSpinner);
        form.addView(keyInput);
        form.addView(customModelInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("إعدادات المفاتيح والنماذج")
                .setView(form)
                .setNeutralButton("ℹ️ حول التطبيق", (d, w) -> showAboutDialog())
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ وتحديث", (d, w) -> {
                    int pos = providerSpinner.getSelectedItemPosition();
                    String k = pos == 0 ? GROQ_KEY : (pos == 1 ? GEMINI_KEY : GITHUB_KEY);
                    preferences.edit()
                            .putString(k, keyInput.getText().toString().trim())
                            .putString(CUSTOM_MODEL, customModelInput.getText().toString().trim())
                            .apply();
                    fetchLiveModelsSilently();
                    Toast.makeText(this, "تم الحفظ وجاري تحديث النماذج...", Toast.LENGTH_SHORT).show();
                })
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#FFD54F"));
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(Color.parseColor("#38BDF8"));
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
        });
        dialog.show();
    }

    private void showAboutDialog() {
        String aboutText = "📱 تطبيق Digit AI Chat\n\n"
                + "🔹 نبذة عن التطبيق:\n"
                + "تطبيق محادثة ذكي فائق الخفة والسرعة، صُمم خصيصاً للعمل بكفاءة عالية على الهواتف ذات الموارد المحدودة بدون استهلاك للذاكرة.\n\n"
                + "🔹 طريقة الاستعمال:\n"
                + "1. افتح الإعدادات وأدخل مفتاح واحد أو أكثر (Groq أو Gemini أو GitHub Models).\n"
                + "2. اضغط (حفظ وتحديث) لجلب أحدث النماذج المتاحة تلقائياً.\n"
                + "3. اختر النموذج المناسب من القائمة العلوية وابدأ المحادثة، مع إمكانية إرفاق الصور والملفات وحفظ المحادثات كملف Word.\n\n"
                + "💌 رسالة خاصة:\n"
                + "صُنع بشغف ليكون رفيقك الذكي السريع في كل وقت.. نتمنى لك تجربة مفيدة وممتعة!";

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("ℹ️ حول تطبيق Digit AI Chat")
                .setMessage(aboutText)
                .setPositiveButton("تم", null)
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            TextView msgView = dialog.findViewById(android.R.id.message);
            if (msgView != null) {
                msgView.setTextColor(Color.parseColor("#FFF59D"));
                msgView.setTextSize(14f);
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#FFD54F"));
        });
        dialog.show();
    }

             private String getSelectedModelRaw() {
        int pos = modelSpinner.getSelectedItemPosition();
        if (pos < 0 || pos >= modelIds.size()) return "";
        String id = modelIds.get(pos);
        return "custom".equals(id) ? preferences.getString(CUSTOM_MODEL, "").trim() : id;
    }

    private void restoreConversation() {
        try {
            JSONArray history = new JSONArray(preferences.getString(CHAT_HISTORY, "[]"));
            for (int i = 0; i < history.length(); i++) {
                JSONObject saved = history.getJSONObject(i);
                ChatSession session = new ChatSession(saved.getString("id"));
                session.title = saved.optString("title", "");
                session.updatedAt = saved.optLong("updatedAt", 0);
                session.modelIndex = saved.optInt("modelIndex", 0);
                JSONArray savedMessages = saved.optJSONArray("messages");
                if (savedMessages != null) {
                    for (int j = 0; j < savedMessages.length(); j++) {
                        JSONObject m = savedMessages.getJSONObject(j);
                        session.messages.add(new ChatMessage(
                                m.getString("role"),
                                m.getString("content"),
                                m.optString("model", "")));
                    }
                }
                savedChats.add(session);
            }
        } catch (JSONException ignored) {}

        String activeId = preferences.getString(ACTIVE_CHAT, "");
        for (ChatSession session : savedChats) {
            if (session.id.equals(activeId)) {
                currentChatId = session.id;
                messages.addAll(session.messages);
                if (session.modelIndex >= 0 && session.modelIndex < modelIds.size()) {
                    modelSpinner.setSelection(session.modelIndex, false);
                    updateWatermarkBackground();
                }
                break;
            }
        }
        renderConversation();
    }

    private void saveCurrentChat() {
        if (messages.isEmpty()) {
            preferences.edit().putString(ACTIVE_CHAT, currentChatId).apply();
            return;
        }
        ChatSession session = findChat(currentChatId);
        if (session == null) {
            session = new ChatSession(currentChatId);
            savedChats.add(session);
        }
        session.messages.clear();
        session.messages.addAll(messages);
        session.modelIndex = modelSpinner.getSelectedItemPosition();
        session.updatedAt = System.currentTimeMillis();
        persistAllChats();
    }

    private void persistAllChats() {
        JSONArray history = new JSONArray();
        try {
            for (ChatSession saved : savedChats) {
                JSONObject item = new JSONObject();
                item.put("id", saved.id);
                item.put("title", saved.title);
                item.put("updatedAt", saved.updatedAt);
                item.put("modelIndex", saved.modelIndex);
                JSONArray savedMessages = new JSONArray();
                for (ChatMessage m : saved.messages) {
                    savedMessages.put(new JSONObject()
                            .put("role", m.role)
                            .put("content", m.content)
                            .put("model", m.model));
                }
                item.put("messages", savedMessages);
                history.put(item);
            }
            preferences.edit()
                    .putString(CHAT_HISTORY, history.toString())
                    .putString(ACTIVE_CHAT, currentChatId)
                    .apply();
        } catch (JSONException ignored) {}
    }

    private ChatSession findChat(String id) {
        for (ChatSession s : savedChats) {
            if (s.id.equals(id)) return s;
        }
        return null;
    }

    private void startNewConversation() {
        saveCurrentChat();
        conversationId++;
        currentChatId = UUID.randomUUID().toString();
        messages.clear();
        clearAttachment();
        preferences.edit().putString(ACTIVE_CHAT, currentChatId).apply();
        renderConversation();
    }

    private void showSavedChats() {
        saveCurrentChat();
        if (savedChats.isEmpty()) {
            Toast.makeText(this, "السجل فارغ حالياً.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] titles = new String[savedChats.size()];
        for (int i = 0; i < savedChats.size(); i++) {
            titles[i] = getSessionTitle(savedChats.get(i));
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("📂 السجل (اختر محادثة)")
                .setItems(titles, (d, which) -> {
                    ChatSession chosen = savedChats.get(which);
                    showChatOptionsDialog(chosen);
                })
                .setNegativeButton("إغلاق", null)
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
        });
        dialog.show();
    }

    private void showChatOptionsDialog(ChatSession session) {
        String title = getSessionTitle(session);
        String[] options = new String[3];
        options[0] = "📖 فتح المحادثة";
        options[1] = "✏️ تغيير الاسم";
        options[2] = "🗑️ حذف";

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (d, action) -> {
                    if (action == 0) {
                        conversationId++;
                        currentChatId = session.id;
                        messages.clear();
                        messages.addAll(session.messages);
                        if (session.modelIndex >= 0 && session.modelIndex < modelIds.size()) {
                            modelSpinner.setSelection(session.modelIndex, false);
                            updateWatermarkBackground();
                        }
                        clearAttachment();
                        preferences.edit().putString(ACTIVE_CHAT, currentChatId).apply();
                        renderConversation();
                    } else if (action == 1) {
                        promptRenameChat(session);
                    } else if (action == 2) {
                        savedChats.remove(session);
                        persistAllChats();
                        if (session.id.equals(currentChatId)) startNewConversation();
                        Toast.makeText(this, "تم حذف المحادثة.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("إلغاء", null)
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
        });
        dialog.show();
                            }
    private void promptRenameChat(ChatSession session) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.LTGRAY);
        input.setHint("اكتب الاسم الجديد للمحادثة");
        input.setText(getSessionTitle(session));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("✏️ تغيير اسم المحادثة")
                .setView(input)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ الاسم", (d, w) -> {
                    String newName = input.getText().toString().trim();
                    if (!newName.isEmpty()) {
                        session.title = newName;
                        persistAllChats();
                        Toast.makeText(this, "تم تغيير الاسم إلى: " + newName, Toast.LENGTH_SHORT).show();
                    }
                })
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#FFD54F"));
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
        });
        dialog.show();
    }

    private String getSessionTitle(ChatSession session) {
        if (session.title != null && !session.title.trim().isEmpty()) {
            return session.title.trim();
        }
        for (ChatMessage m : session.messages) {
            if ("user".equals(m.role) && !m.content.trim().isEmpty()) {
                String clean = m.content.trim().replace('\n', ' ');
                return clean.length() > 32 ? clean.substring(0, 32) + "..." : clean;
            }
        }
        return "محادثة محفوظة";
    }

    private String getModelBadge(String modelId) {
        if (modelId == null) return "🤖";
        String m = modelId.toLowerCase(Locale.US);
        if (m.contains("gemini")) return "✨ Gemini";
        if (m.contains("deepseek")) return "🐋 DeepSeek";
        if (m.contains("qwen")) return "⚡ Qwen";
        if (m.contains("gpt-4")) return "🤖 GPT-4o";
        if (m.contains("gpt")) return "⚡ GPT OSS";
        return "⚡ AI";
    }

    private void renderConversation() {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (ChatMessage msg : messages) {
            if ("user".equals(msg.role)) {
                int boxStart = sb.length();
                sb.append(" 🟢 سؤالك: ");
                sb.setSpan(new ForegroundColorSpan(Color.parseColor("#39FF14")), boxStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), boxStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                int textStart = sb.length();
                sb.append(msg.content).append(" \n");
                sb.setSpan(new ForegroundColorSpan(Color.parseColor("#B9F6CA")), textStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new BackgroundColorSpan(Color.parseColor("#2210B981")), boxStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append("\n");
            } else {
                int badgeStart = sb.length();
                sb.append(getModelBadge(msg.model)).append(":\n");
                sb.setSpan(new ForegroundColorSpan(Color.parseColor("#FFD700")), badgeStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), badgeStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                appendColoredAssistantText(sb, msg.content);
                sb.append("\n\n");
            }
        }
        chatText.setText(sb);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void appendColoredAssistantText(SpannableStringBuilder sb, String text) {
        if (text == null) return;
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();

            if (trimmed.startsWith("#")) {
                String cleanHeader = trimmed.replaceAll("^#+\\s*", "").replace("**", "");
                int start = sb.length();
                sb.append(cleanHeader);
                int end = sb.length();
                sb.setSpan(new ForegroundColorSpan(Color.parseColor("#38BDF8")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new TypefaceSpan("serif"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new RelativeSizeSpan(1.15f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                int start = sb.length();
                if (trimmed.matches("^\\|[\\s\\-:|]+\\|\$")) {
                    sb.append("────────────────────────");
                } else {
                    String formattedRow = trimmed.replace("|", " │ ").trim();
                    sb.append(formattedRow);
                }
                int end = sb.length();
                sb.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new RelativeSizeSpan(0.88f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new ForegroundColorSpan(Color.parseColor("#E0F2FE")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new BackgroundColorSpan(Color.parseColor("#1A38BDF8")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("```")) {
                continue;
            } else {
                int defaultColor = Color.parseColor("#FFF59D");
                if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                    line = "• " + trimmed.substring(2);
                    defaultColor = Color.parseColor("#FFE082");
                }

                String[] parts = line.split("\\*\\*");
                for (int p = 0; p < parts.length; p++) {
                    String part = parts[p];
                    if (part.isEmpty()) continue;
                    int pStart = sb.length();
                    sb.append(part);
                    int pEnd = sb.length();

                    boolean isBold = (p % 2 == 1);
                    sb.setSpan(new ForegroundColorSpan(isBold ? Color.parseColor("#FFD54F") : defaultColor),
                            pStart, pEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (isBold) {
                        sb.setSpan(new StyleSpan(Typeface.BOLD), pStart, pEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
            }
            if (i < lines.length - 1) sb.append("\n");
        }
                    }
    private void copyLastReply() {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("assistant".equals(messages.get(i).role)) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("DigitAI Reply", messages.get(i).content));
                    Toast.makeText(this, "تم نسخ آخر رد.", Toast.LENGTH_SHORT).show();
                }
                return;
            }
        }
        Toast.makeText(this, "لا يوجد رد لنسخه.", Toast.LENGTH_SHORT).show();
    }

    private void promptExportFileName() {
        if (messages.isEmpty()) {
            Toast.makeText(this, "المحادثة فارغة، لا يوجد شيء لحفظه.", Toast.LENGTH_SHORT).show();
            return;
        }
        String defaultName = "DigitAI_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.LTGRAY);
        input.setHint("اكتب اسم ملف الوورد");
        input.setText(defaultName);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("📄 حفظ كملف وورد (Downloads/DigitAI)")
                .setView(input)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ", (d, w) -> {
                    String rawName = input.getText().toString().trim();
                    if (rawName.isEmpty()) rawName = defaultName;
                    rawName = rawName.replaceAll("[\\\\/:*?\"<>|]", "_");
                    if (!rawName.toLowerCase(Locale.US).endsWith(".docx")) {
                        rawName += ".docx";
                    }
                    pendingExportFileName = rawName;
                    checkPermissionAndExport();
                })
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#FFD54F"));
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
        });
        dialog.show();
    }

    private void checkPermissionAndExport() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, EXPORT_PERMISSION_REQUEST);
            return;
        }
        exportToDocxInDownloads(pendingExportFileName);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == EXPORT_PERMISSION_REQUEST && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            exportToDocxInDownloads(pendingExportFileName);
        } else if (requestCode == EXPORT_PERMISSION_REQUEST) {
            Toast.makeText(this, "يجب منح إذن التخزين لحفظ الملف.", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportToDocxInDownloads(String fileName) {
        List<ChatMessage> snapshot = new ArrayList<>(messages);
        executor.execute(() -> {
            try {
                byte[] docxBytes = buildValidArabicDocx(snapshot);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                    values.put(MediaStore.Downloads.MIME_TYPE,
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
                    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DigitAI");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) throw new IOException("تعذر إنشاء الملف في مجلد التنزيلات.");
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new IOException("تعذر الكتابة في الملف.");
                        out.write(docxBytes);
                    }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS), "DigitAI");
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IOException("تعذر إنشاء مجلد Downloads/DigitAI");
                    }
                    File outFile = new File(dir, fileName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(docxBytes);
                    }
                }
                runOnUiThread(() -> Toast.makeText(this,
                        "✅ تم الحفظ في:\nDownloads/DigitAI/" + fileName,
                        Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "فشل حفظ الملف: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
                        }
    private byte[] buildValidArabicDocx(List<ChatMessage> chatList) throws IOException {
        String p = "http" + "://";
        String sch = p + "schemas." + "openxmlformats" + ".org/";
        String wNs = sch + "wordprocessingml/2006/main";
        String ctNs = sch + "package/2006/content-types";
        String relNs = sch + "package/2006/relationships";
        String docRelType = sch + "officeDocument/2006/relationships/officeDocument";

        StringBuilder docXml = new StringBuilder();
        docXml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
              .append("<w:document xmlns:w=\"").append(wNs).append("\">")
              .append("<w:body>");

        for (ChatMessage msg : chatList) {
            boolean isUser = "user".equals(msg.role);
            String sender = isUser ? "السؤال:" : getModelBadge(msg.model) + ":";
            String colorHex = isUser ? "1B5E20" : "0D47A1";
            appendDocxParagraph(docXml, sender, colorHex, true);

            String[] lines = msg.content.split("\n");
            for (String line : lines) {
                appendDocxParagraph(docXml, line, "000000", false);
            }
            appendDocxParagraph(docXml, "", "000000", false);
        }

        docXml.append("</w:body></w:document>");

        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"" + ctNs + "\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "</Types>";

        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"" + relNs + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + docRelType + "\" Target=\"word/document.xml\"/>"
                + "</Relationships>";

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write(contentTypes.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("_rels/.rels"));
            zos.write(rels.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write(docXml.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private void appendDocxParagraph(StringBuilder sb, String text, String colorHex, boolean bold) {
        String escaped = escapeXml(text);
        sb.append("<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rtl/>")
          .append("<w:color w:val=\"").append(colorHex).append("\"/>");
        if (bold) sb.append("<w:b/><w:bCs/>");
        sb.append("</w:rPr><w:t xml:space=\"preserve\">").append(escaped).append("</w:t></w:r></w:p>");
    }

    private String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private void toggleControls() {
        setControlsHidden(!controlsHidden);
    }

    private void setControlsHidden(boolean hidden) {
        controlsHidden = hidden;
        int vis = hidden ? View.GONE : View.VISIBLE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        fullScreenButton.setImageResource(hidden
                ? android.R.drawable.arrow_down_float
                : android.R.drawable.arrow_up_float);
    }

    private static class ChatMessage {
        final String role;
        final String content;
        final String model;

        ChatMessage(String role, String content, String model) {
            this.role = role;
            this.content = content;
            this.model = model;
        }
    }

    private static class ChatSession {
        final String id;
        String title = "";
        long updatedAt;
        int modelIndex;
        final List<ChatMessage> messages = new ArrayList<>();

        ChatSession(String id) {
            this.id = id;
        }
    }
}
