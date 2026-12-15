package com.digit.aichat;

import android.Manifest;
import android.content.ContentValues;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "api_keys";
    private static final String GROQ_KEY = "groq_api_key";
    private static final String GEMINI_KEY = "gemini_api_key";
    private static final int EXPORT_PERMISSION_REQUEST = 41;

    private static final String[] MODEL_IDS = {
            "llama-3.3-70b-versatile",
            "deepseek-r1-distill-llama-70b",
            "qwen-qwq-32b",
            "gemini-2.5-flash"
    };
    private static final String[] MODEL_LABELS = {
            "Groq · Llama 3.3 70B",
            "Groq · DeepSeek R1 70B",
            "Groq · Qwen QwQ 32B",
            "Gemini · 2.5 Flash"
    };

    private final List<ChatMessage> messages = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private SharedPreferences preferences;
    private Spinner modelSpinner;
    private Button sendButton;
    private EditText messageInput;
    private TextView chatText;
    private ScrollView chatScroll;
    private View topBar;
    private View bottomBar;
    private ImageButton fullScreenButton;
    private boolean controlsHidden;
    private boolean exportAfterPermission;
    private int conversationId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(android.graphics.Color.BLACK);
        getWindow().setNavigationBarColor(android.graphics.Color.BLACK);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(R.layout.activity_main);

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        modelSpinner = findViewById(R.id.modelSpinner);
        sendButton = findViewById(R.id.sendButton);
        messageInput = findViewById(R.id.messageInput);
        chatText = findViewById(R.id.chatText);
        chatScroll = findViewById(R.id.chatScroll);
        topBar = findViewById(R.id.topBar);
        bottomBar = findViewById(R.id.bottomBar);
        fullScreenButton = findViewById(R.id.fullScreenButton);

        modelSpinner.setAdapter(createWhiteSpinnerAdapter(MODEL_LABELS));

        findViewById(R.id.keysButton).setOnClickListener(view -> showApiKeyDialog());
        findViewById(R.id.newButton).setOnClickListener(view -> clearConversation());
        findViewById(R.id.copyButton).setOnClickListener(view -> copyConversation());
        findViewById(R.id.exportButton).setOnClickListener(view -> requestExport());
        sendButton.setOnClickListener(view -> sendMessage());
        fullScreenButton.setOnClickListener(view -> toggleControls());
        messageInput.setOnEditorActionListener((textView, actionId, event) -> {
            sendMessage();
            return true;
        });
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void sendMessage() {
        String prompt = messageInput.getText().toString().trim();
        if (prompt.isEmpty()) {
            return;
        }

        int modelIndex = modelSpinner.getSelectedItemPosition();
        boolean gemini = modelIndex == 3;
        String apiKey = preferences.getString(gemini ? GEMINI_KEY : GROQ_KEY, "");
        if (apiKey == null || apiKey.trim().isEmpty()) {
            showApiKeyDialog();
            Toast.makeText(this, "Add an API key before sending.", Toast.LENGTH_SHORT).show();
            return;
        }

        messageInput.setText("");
        messages.add(new ChatMessage("user", prompt));
        renderConversation();
        sendButton.setEnabled(false);
        int requestConversationId = conversationId;
        List<ChatMessage> requestHistory = new ArrayList<>(messages);

        executor.execute(() -> {
            try {
                String answer = gemini
                        ? callGemini(apiKey, MODEL_IDS[modelIndex], requestHistory)
                        : callGroq(apiKey, MODEL_IDS[modelIndex], requestHistory);
                runOnUiThread(() -> {
                    if (requestConversationId == conversationId) {
                        messages.add(new ChatMessage("assistant", answer));
                        renderConversation();
                        sendButton.setEnabled(true);
                        setControlsHidden(true);
                    }
                });
            } catch (IOException | JSONException exception) {
                runOnUiThread(() -> {
                    if (requestConversationId == conversationId) {
                        appendError(exception.getMessage());
                        sendButton.setEnabled(true);
                    }
                });
            }
        });
    }

    private String callGroq(String apiKey, String model, List<ChatMessage> history)
            throws IOException, JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray chatMessages = new JSONArray();
        for (ChatMessage message : history) {
            JSONObject item = new JSONObject();
            item.put("role", message.role);
            item.put("content", message.content);
            chatMessages.put(item);
        }
        body.put("messages", chatMessages);

        JSONObject response = postJson(
                new URL("https://api.groq.com/openai/v1/chat/completions"),
                apiKey,
                body.toString());
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new JSONException("Groq returned no chat choices.");
        }
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        if (message == null || message.optString("content").trim().isEmpty()) {
            throw new JSONException("Groq returned an empty reply.");
        }
        return message.getString("content").trim();
    }

    private String callGemini(String apiKey, String model, List<ChatMessage> history)
            throws IOException, JSONException {
        String encodedKey = URLEncoder.encode(apiKey, StandardCharsets.UTF_8.name());
        JSONObject body = new JSONObject();
        JSONArray contents = new JSONArray();
        for (ChatMessage message : history) {
            JSONObject content = new JSONObject();
            content.put("role", "assistant".equals(message.role) ? "model" : "user");
            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("text", message.content));
            content.put("parts", parts);
            contents.put(content);
        }
        body.put("contents", contents);

        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                + model + ":generateContent?key=" + encodedKey);
        JSONObject response = postJson(url, null, body.toString());
        JSONArray candidates = response.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            throw new JSONException("Gemini returned no response candidates.");
        }
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts == null) {
            throw new JSONException("Gemini returned no response text.");
        }
        StringBuilder answer = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            String text = parts.getJSONObject(i).optString("text");
            if (!text.isEmpty()) {
                if (answer.length() > 0) {
                    answer.append('\n');
                }
                answer.append(text);
            }
        }
        if (answer.length() == 0) {
            throw new JSONException("Gemini returned an empty reply.");
        }
        return answer.toString().trim();
    }

    private JSONObject postJson(URL url, String apiKey, String requestBody)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(90000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (apiKey != null) {
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
        }

        try {
            byte[] body = requestBody.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            InputStream responseStream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            String responseBody = readStream(responseStream);
            if (status < 200 || status >= 300) {
                String detail = responseBody;
                try {
                    JSONObject errorResponse = new JSONObject(responseBody);
                    JSONObject error = errorResponse.optJSONObject("error");
                    if (error != null) {
                        detail = error.optString("message", responseBody);
                    }
                } catch (JSONException ignored) {
                    // Keep the raw response when the server does not return JSON.
                }
                throw new IOException("API request failed (" + status + "): " + detail);
            }
            return new JSONObject(responseBody);
        } finally {
            connection.disconnect();
        }
    }

    private String readStream(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void showApiKeyDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), 0);

        Spinner providerSpinner = new Spinner(this);
        providerSpinner.setAdapter(createWhiteSpinnerAdapter(new String[]{"Groq", "Gemini"}));
        providerSpinner.setSelection(modelSpinner.getSelectedItemPosition() == 3 ? 1 : 0);

        EditText keyInput = new EditText(this);
        keyInput.setSingleLine(true);
        keyInput.setHint("Paste API key");
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setTextColor(android.graphics.Color.WHITE);
        keyInput.setHintTextColor(android.graphics.Color.LTGRAY);
        keyInput.setText(preferences.getString(
                providerSpinner.getSelectedItemPosition() == 1 ? GEMINI_KEY : GROQ_KEY, ""));

        providerSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                       int position, long id) {
                keyInput.setText(preferences.getString(position == 1 ? GEMINI_KEY : GROQ_KEY, ""));
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        form.addView(providerSpinner);
        form.addView(keyInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("API keys")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialogInterface, which) -> {
                    String preferenceKey = providerSpinner.getSelectedItemPosition() == 1
                            ? GEMINI_KEY : GROQ_KEY;
                    String key = keyInput.getText().toString().trim();
                    preferences.edit().putString(preferenceKey, key).apply();
                    Toast.makeText(this, "API key saved on this device.", Toast.LENGTH_SHORT).show();
                })
                .create();
        dialog.setOnShowListener(dialogInterface -> {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(android.graphics.Color.WHITE);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(android.graphics.Color.WHITE);
        });
        dialog.show();
    }

    private void clearConversation() {
        conversationId++;
        messages.clear();
        chatText.setText("");
        sendButton.setEnabled(true);
        setControlsHidden(false);
    }

    private ArrayAdapter<String> createWhiteSpinnerAdapter(String[] labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                return setSpinnerTextColor(super.getView(position, convertView, parent));
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                return setSpinnerTextColor(super.getDropDownView(position, convertView, parent));
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private View setSpinnerTextColor(View view) {
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(android.graphics.Color.WHITE);
        }
        return view;
    }

    private void copyConversation() {
        String text = chatText.getText().toString();
        if (text.isEmpty()) {
            Toast.makeText(this, "There is no chat to copy.", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Digit AI Chat", text));
        Toast.makeText(this, "Chat copied.", Toast.LENGTH_SHORT).show();
    }

    private void renderConversation() {
        StringBuilder transcript = new StringBuilder();
        for (ChatMessage message : messages) {
            if (transcript.length() > 0) {
                transcript.append("\n\n");
            }
            transcript.append("assistant".equals(message.role) ? "Assistant:\n" : "You:\n");
            transcript.append(message.content);
        }
        chatText.setText(transcript.toString());
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void appendError(String error) {
        String detail = error == null || error.trim().isEmpty() ? "Unknown request error." : error;
        String current = chatText.getText().toString();
        chatText.setText(current.isEmpty()
                ? "Error: " + detail : current + "\n\nError: " + detail);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void toggleControls() {
        setControlsHidden(!controlsHidden);
    }

    private void setControlsHidden(boolean hidden) {
        controlsHidden = hidden;
        topBar.setVisibility(hidden ? View.GONE : View.VISIBLE);
        bottomBar.setVisibility(hidden ? View.GONE : View.VISIBLE);
        fullScreenButton.setImageResource(
                hidden ? android.R.drawable.arrow_down_float : android.R.drawable.arrow_up_float);
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) fullScreenButton.getLayoutParams();
        params.bottomMargin = dp(hidden ? 16 : 76);
        fullScreenButton.setLayoutParams(params);
    }

    private void requestExport() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            exportAfterPermission = true;
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    EXPORT_PERMISSION_REQUEST);
            return;
        }
        exportChat();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == EXPORT_PERMISSION_REQUEST && exportAfterPermission) {
            exportAfterPermission = false;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                exportChat();
            } else {
                Toast.makeText(this, "Storage permission is required to export the document.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void exportChat() {
        String transcript = chatText.getText().toString();
        if (transcript.trim().isEmpty()) {
            Toast.makeText(this, "There is no chat to export.", Toast.LENGTH_SHORT).show();
            return;
        }
        String fileName = "Digit-AI-Chat-" + new SimpleDateFormat(
                "yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".doc";
        byte[] document = toRtf(transcript).getBytes(StandardCharsets.UTF_8);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                values.put(MediaStore.Downloads.MIME_TYPE, "application/msword");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new IOException("Could not create a file in Downloads.");
                }
                try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                    if (output == null) {
                        throw new IOException("Could not open the exported document.");
                    }
                    output.write(document);
                } catch (IOException exception) {
                    getContentResolver().delete(uri, null, null);
                    throw exception;
                }
                ContentValues completed = new ContentValues();
                completed.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, completed, null, null);
            } else {
                File downloads = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                if (!downloads.exists() && !downloads.mkdirs()) {
                    throw new IOException("Could not create the Downloads folder.");
                }
                File outputFile = new File(downloads, fileName);
                try (FileOutputStream output = new FileOutputStream(outputFile)) {
                    output.write(document);
                }
            }
            Toast.makeText(this, "Saved " + fileName + " to Downloads.", Toast.LENGTH_LONG).show();
        } catch (IOException exception) {
            Toast.makeText(this, "Export failed: " + exception.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String toRtf(String text) {
        StringBuilder rtf = new StringBuilder("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}\\f0\\fs22 ");
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character == '\\' || character == '{' || character == '}') {
                rtf.append('\\').append(character);
            } else if (character == '\n') {
                rtf.append("\\par ");
            } else if (character == '\r') {
                continue;
            } else if (character < 0x20 && character != '\t') {
                continue;
            } else if (character > 0x7f) {
                int signedCharacter = character > 0x7fff ? character - 0x10000 : character;
                rtf.append("\\u").append(signedCharacter).append('?');
            } else {
                rtf.append(character);
            }
        }
        return rtf.append('}').toString();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class ChatMessage {
        final String role;
        final String content;

        ChatMessage(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }
}
