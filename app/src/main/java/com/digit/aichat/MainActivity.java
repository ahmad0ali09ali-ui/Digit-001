package com.digit.aichat;

import android.Manifest;
import android.content.ContentValues;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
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

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "api_keys";
    private static final String GROQ_KEY = "groq_api_key";
    private static final String GEMINI_KEY = "gemini_api_key";
    private static final String CHAT_HISTORY = "chat_history";
    private static final String ACTIVE_CHAT = "active_chat_id";
    private static final String CUSTOM_MODEL = "custom_model_id";
    private static final String SELECTED_MODEL = "selected_model";
    private static final int EXPORT_PERMISSION_REQUEST = 41;
    private static final int ATTACH_FILE_REQUEST = 42;
    private static final int CUSTOM_MODEL_INDEX = 6;
    private static final int MAX_ATTACHMENT_CHARS = 15000;

    private static final String[] MODEL_IDS = {
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b",
            "qwen/qwen3-32b",
            "meta-llama/llama-4-scout-17b-16e-instruct",
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            ""
    };
    private static final String[] MODEL_LABELS = {
            "Groq · GPT OSS 120B",
            "Groq · GPT OSS 20B",
            "Groq · Qwen3 32B",
            "Groq · Llama 4 Scout",
            "Gemini · 2.5 Flash",
            "Gemini · 2.5 Pro",
            "Custom model ID"
    };

    private final List<ChatMessage> messages = new ArrayList<>();
    private final List<ChatSession> savedChats = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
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
    private boolean exportAfterPermission;
    private int conversationId;
    private String currentChatId = UUID.randomUUID().toString();
    private String attachmentContent = "";
    private String attachmentName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(android.graphics.Color.BLACK);
        getWindow().setNavigationBarColor(android.graphics.Color.BLACK);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(R.layout.activity_main);

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        PDFBoxResourceLoader.init(getApplicationContext());
        modelSpinner = findViewById(R.id.modelSpinner);
        sendButton = findViewById(R.id.sendButton);
        messageInput = findViewById(R.id.messageInput);
        chatText = findViewById(R.id.chatText);
        attachedFileName = findViewById(R.id.attachedFileName);
        chatScroll = findViewById(R.id.chatScroll);
        topBar = findViewById(R.id.topBar);
        bottomBar = findViewById(R.id.bottomBar);
        fullScreenButton = findViewById(R.id.fullScreenButton);

        modelSpinner.setAdapter(createWhiteSpinnerAdapter(MODEL_LABELS));
        modelSpinner.setSelection(preferences.getInt(SELECTED_MODEL, 0));
        modelSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                       int position, long id) {
                preferences.edit().putInt(SELECTED_MODEL, position).apply();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        findViewById(R.id.keysButton).setOnClickListener(view -> showApiKeyDialog());
        findViewById(R.id.newButton).setOnClickListener(view -> startNewConversation());
        findViewById(R.id.chatsButton).setOnClickListener(view -> showSavedChats());
        findViewById(R.id.copyButton).setOnClickListener(view -> copyLastReply());
        findViewById(R.id.exportButton).setOnClickListener(view -> requestExport());
        findViewById(R.id.attachButton).setOnClickListener(view -> chooseAttachment());
        sendButton.setOnClickListener(view -> sendMessage());
        fullScreenButton.setOnClickListener(view -> toggleControls());
        messageInput.setOnEditorActionListener((textView, actionId, event) -> {
            sendMessage();
            return true;
        });
        restoreConversation();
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
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/*",
                "application/json",
                "application/xml",
                "application/rtf",
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        });
        startActivityForResult(intent, ATTACH_FILE_REQUEST);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != ATTACH_FILE_REQUEST || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        executor.execute(() -> {
            try {
                String name = getDisplayName(uri);
                String content = readAttachment(uri, name);
                runOnUiThread(() -> {
                    attachmentName = name;
                    attachmentContent = content;
                    attachedFileName.setText("Attached: " + name);
                    attachedFileName.setVisibility(View.VISIBLE);
                });
            } catch (IOException | RuntimeException exception) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Could not read attachment: " + exception.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    private String getDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameColumn >= 0) {
                    return cursor.getString(nameColumn);
                }
            }
        }
        String path = uri.getLastPathSegment();
        return path == null ? "attached-file" : path;
    }

    private String readAttachment(Uri uri, String name) throws IOException {
        String lowerName = name.toLowerCase(Locale.US);
        if (lowerName.endsWith(".pdf")) {
            try (InputStream input = getContentResolver().openInputStream(uri);
                 PDDocument document = PDDocument.load(input)) {
                String text = new PDFTextStripper().getText(document);
                return limitCharacters(text, MAX_ATTACHMENT_CHARS);
            }
        }
        if (lowerName.endsWith(".docx")) {
            try (InputStream input = getContentResolver().openInputStream(uri);
                 ZipInputStream zip = new ZipInputStream(input)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if ("word/document.xml".equals(entry.getName())) {
                        return readDocxText(zip);
                    }
                }
                throw new IOException("The DOCX file does not contain document text.");
            }
        }
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) {
                throw new IOException("The selected file could not be opened.");
            }
            String text = readLimitedText(input, MAX_ATTACHMENT_CHARS);
            if (lowerName.endsWith(".rtf") || lowerName.endsWith(".doc")) {
                text = stripRtf(text);
            }
            return text;
        }
    }

    private String readLimitedText(InputStream input, int limit) throws IOException {
        InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
        StringBuilder text = new StringBuilder(Math.min(limit, 4096));
        char[] buffer = new char[2048];
        int count;
        while (text.length() < limit
                && (count = reader.read(buffer, 0, Math.min(buffer.length, limit - text.length()))) != -1) {
            text.append(buffer, 0, count);
        }
        return text.toString();
    }

    private String readDocxText(InputStream input) throws IOException {
        try {
            XmlPullParser parser = android.util.Xml.newPullParser();
            parser.setInput(input, StandardCharsets.UTF_8.name());
            StringBuilder text = new StringBuilder();
            int event;
            while (text.length() < MAX_ATTACHMENT_CHARS
                    && (event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.TEXT) {
                    text.append(parser.getText());
                } else if (event == XmlPullParser.END_TAG
                        && ("p".equals(parser.getName()) || "tr".equals(parser.getName()))) {
                    text.append('\n');
                }
            }
            return limitCharacters(text.toString(), MAX_ATTACHMENT_CHARS);
        } catch (org.xmlpull.v1.XmlPullParserException exception) {
            throw new IOException("The DOCX document could not be decoded.", exception);
        }
    }

    private String stripRtf(String rtf) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rtf.length(); i++) {
            char current = rtf.charAt(i);
            if (current == '{' || current == '}') {
                continue;
            }
            if (current != '\\') {
                text.append(current);
                continue;
            }
            if (++i >= rtf.length()) {
                break;
            }
            char escaped = rtf.charAt(i);
            if (escaped == '\\' || escaped == '{' || escaped == '}') {
                text.append(escaped);
            } else if (escaped == '\'') {
                if (i + 2 < rtf.length()) {
                    try {
                        text.append((char) Integer.parseInt(rtf.substring(i + 1, i + 3), 16));
                        i += 2;
                    } catch (NumberFormatException ignored) {
                        // Ignore malformed RTF escape sequences.
                    }
                }
            } else if (Character.isLetter(escaped)) {
                int start = i;
                while (i < rtf.length() && Character.isLetter(rtf.charAt(i))) {
                    i++;
                }
                String control = rtf.substring(start, i);
                if (i < rtf.length() && (rtf.charAt(i) == '-' || Character.isDigit(rtf.charAt(i)))) {
                    i++;
                    while (i < rtf.length() && Character.isDigit(rtf.charAt(i))) {
                        i++;
                    }
                }
                if (i < rtf.length() && rtf.charAt(i) == ' ') {
                    // Consume the delimiter after a control word.
                } else {
                    i--;
                }
                if ("par".equals(control) || "line".equals(control)) {
                    text.append('\n');
                } else if ("tab".equals(control)) {
                    text.append('\t');
                }
            }
        }
        return limitCharacters(text.toString(), MAX_ATTACHMENT_CHARS);
    }

    private String limitCharacters(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit);
    }

    private void clearAttachment() {
        attachmentContent = "";
        attachmentName = "";
        attachedFileName.setText("");
        attachedFileName.setVisibility(View.GONE);
    }

    private void sendMessage() {
        String prompt = messageInput.getText().toString().trim();
        if (!attachmentContent.isEmpty()) {
            String attachmentPrompt = "Attached file (" + attachmentName + "):\n"
                    + attachmentContent;
            prompt = prompt.isEmpty() ? attachmentPrompt : prompt + "\n\n" + attachmentPrompt;
        }
        if (prompt.isEmpty()) {
            return;
        }

        String model = getSelectedModelId();
        if (model.isEmpty()) {
            showApiKeyDialog();
            Toast.makeText(this, "Enter a custom model ID in settings before sending.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        boolean gemini = isGeminiModel(model);
        String apiKey = preferences.getString(gemini ? GEMINI_KEY : GROQ_KEY, "");
        if (apiKey == null || apiKey.trim().isEmpty()) {
            showApiKeyDialog();
            Toast.makeText(this, "Add an API key before sending.", Toast.LENGTH_SHORT).show();
            return;
        }

        messageInput.setText("");
        messages.add(new ChatMessage("user", prompt));
        clearAttachment();
        renderConversation();
        saveCurrentChat();
        sendButton.setEnabled(false);
        int requestConversationId = conversationId;
        List<ChatMessage> requestHistory = new ArrayList<>(messages);

        executor.execute(() -> {
            try {
                String answer = gemini
                        ? callGemini(apiKey, model, requestHistory)
                        : callGroq(apiKey, model, requestHistory);
                runOnUiThread(() -> {
                    if (requestConversationId == conversationId) {
                        messages.add(new ChatMessage("assistant", answer));
                        renderConversation();
                        saveCurrentChat();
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
        providerSpinner.setSelection(isGeminiModel(getSelectedModelId()) ? 1 : 0);

        EditText keyInput = new EditText(this);
        keyInput.setSingleLine(true);
        keyInput.setHint("Paste API key");
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setTextColor(android.graphics.Color.WHITE);
        keyInput.setHintTextColor(android.graphics.Color.LTGRAY);
        keyInput.setText(preferences.getString(
                providerSpinner.getSelectedItemPosition() == 1 ? GEMINI_KEY : GROQ_KEY, ""));

        EditText customModelInput = new EditText(this);
        customModelInput.setSingleLine(true);
        customModelInput.setHint("Optional custom model ID");
        customModelInput.setInputType(InputType.TYPE_CLASS_TEXT);
        customModelInput.setTextColor(android.graphics.Color.WHITE);
        customModelInput.setHintTextColor(android.graphics.Color.LTGRAY);
        customModelInput.setText(preferences.getString(CUSTOM_MODEL, ""));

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
        form.addView(customModelInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("API keys")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialogInterface, which) -> {
                    String preferenceKey = providerSpinner.getSelectedItemPosition() == 1
                            ? GEMINI_KEY : GROQ_KEY;
                    String key = keyInput.getText().toString().trim();
                    String customModel = customModelInput.getText().toString().trim();
                    preferences.edit()
                            .putString(preferenceKey, key)
                            .putString(CUSTOM_MODEL, customModel)
                            .apply();
                    Toast.makeText(this, "Settings saved on this device.", Toast.LENGTH_SHORT).show();
                })
                .create();
        dialog.setOnShowListener(dialogInterface -> {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(android.graphics.Color.WHITE);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(android.graphics.Color.WHITE);
        });
        dialog.show();
    }

    private String getSelectedModelId() {
        int position = modelSpinner.getSelectedItemPosition();
        return position == CUSTOM_MODEL_INDEX
                ? preferences.getString(CUSTOM_MODEL, "").trim()
                : MODEL_IDS[position];
    }

    private boolean isGeminiModel(String model) {
        return model != null && model.toLowerCase(Locale.US).startsWith("gemini-");
    }

    private void restoreConversation() {
        try {
            JSONArray history = new JSONArray(preferences.getString(CHAT_HISTORY, "[]"));
            for (int i = 0; i < history.length(); i++) {
                JSONObject saved = history.getJSONObject(i);
                ChatSession session = new ChatSession(saved.getString("id"));
                session.updatedAt = saved.optLong("updatedAt", 0);
                session.modelIndex = saved.optInt("modelIndex", 0);
                JSONArray savedMessages = saved.optJSONArray("messages");
                if (savedMessages != null) {
                    for (int j = 0; j < savedMessages.length(); j++) {
                        JSONObject message = savedMessages.getJSONObject(j);
                        session.messages.add(new ChatMessage(
                                message.getString("role"), message.getString("content")));
                    }
                }
                savedChats.add(session);
            }
        } catch (JSONException exception) {
            Toast.makeText(this, "Could not load saved chats: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }

        String activeId = preferences.getString(ACTIVE_CHAT, "");
        for (ChatSession session : savedChats) {
            if (session.id.equals(activeId)) {
                currentChatId = session.id;
                messages.addAll(session.messages);
                modelSpinner.setSelection(session.modelIndex);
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
        JSONArray history = new JSONArray();
        try {
            for (ChatSession saved : savedChats) {
                JSONObject item = new JSONObject();
                item.put("id", saved.id);
                item.put("updatedAt", saved.updatedAt);
                item.put("modelIndex", saved.modelIndex);
                JSONArray savedMessages = new JSONArray();
                for (ChatMessage message : saved.messages) {
                    savedMessages.put(new JSONObject()
                            .put("role", message.role)
                            .put("content", message.content));
                }
                item.put("messages", savedMessages);
                history.put(item);
            }
            preferences.edit()
                    .putString(CHAT_HISTORY, history.toString())
                    .putString(ACTIVE_CHAT, currentChatId)
                    .apply();
        } catch (JSONException exception) {
            Toast.makeText(this, "Could not save chat: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private ChatSession findChat(String id) {
        for (ChatSession session : savedChats) {
            if (session.id.equals(id)) {
                return session;
            }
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
        sendButton.setEnabled(true);
        setControlsHidden(false);
        renderConversation();
    }

    private void showSavedChats() {
        saveCurrentChat();
        if (savedChats.isEmpty()) {
            Toast.makeText(this, "There are no saved chats yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[savedChats.size()];
        for (int i = 0; i < savedChats.size(); i++) {
            ChatSession session = savedChats.get(i);
            String title = "Chat";
            for (ChatMessage message : session.messages) {
                if ("user".equals(message.role)) {
                    title = message.content.replace('\n', ' ').trim();
                    if (title.length() > 44) {
                        title = title.substring(0, 44) + "…";
                    }
                    break;
                }
            }
            String date = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                    .format(new Date(session.updatedAt));
            labels[i] = title + " · " + date;
        }

        final int[] selected = {0};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Saved chats")
                .setSingleChoiceItems(labels, 0, (dialogInterface, which) -> selected[0] = which)
                .setPositiveButton("Load", (dialogInterface, which) ->
                        loadConversation(savedChats.get(selected[0])))
                .setNeutralButton("Delete", (dialogInterface, which) -> {
                    ChatSession toDelete = savedChats.get(selected[0]);
                    new AlertDialog.Builder(this)
                            .setTitle("Delete saved chat?")
                            .setMessage("This chat will be removed from this device.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete", (confirmDialog, confirmWhich) ->
                                    deleteConversation(toDelete))
                            .show();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
    }

    private void loadConversation(ChatSession session) {
        conversationId++;
        currentChatId = session.id;
        messages.clear();
        messages.addAll(session.messages);
        clearAttachment();
        modelSpinner.setSelection(session.modelIndex);
        preferences.edit().putString(ACTIVE_CHAT, currentChatId).apply();
        sendButton.setEnabled(true);
        setControlsHidden(false);
        renderConversation();
    }

    private void deleteConversation(ChatSession session) {
        savedChats.remove(session);
        if (currentChatId.equals(session.id)) {
            conversationId++;
            currentChatId = UUID.randomUUID().toString();
            messages.clear();
            clearAttachment();
            renderConversation();
        }
        persistSavedChats();
        Toast.makeText(this, "Saved chat deleted.", Toast.LENGTH_SHORT).show();
    }

    private void persistSavedChats() {
        JSONArray history = new JSONArray();
        try {
            for (ChatSession saved : savedChats) {
                JSONObject item = new JSONObject();
                item.put("id", saved.id);
                item.put("updatedAt", saved.updatedAt);
                item.put("modelIndex", saved.modelIndex);
                JSONArray savedMessages = new JSONArray();
                for (ChatMessage message : saved.messages) {
                    savedMessages.put(new JSONObject()
                            .put("role", message.role)
                            .put("content", message.content));
                }
                item.put("messages", savedMessages);
                history.put(item);
            }
            preferences.edit()
                    .putString(CHAT_HISTORY, history.toString())
                    .putString(ACTIVE_CHAT, currentChatId)
                    .apply();
        } catch (JSONException exception) {
            Toast.makeText(this, "Could not save chat list: " + exception.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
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

    private void copyLastReply() {
        String lastReply = "";
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("assistant".equals(messages.get(i).role)) {
                lastReply = messages.get(i).content;
                break;
            }
        }
        if (lastReply.isEmpty()) {
            Toast.makeText(this, "There is no reply to copy.", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Digit AI Chat", lastReply));
        Toast.makeText(this, "Last reply copied.", Toast.LENGTH_SHORT).show();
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

    private static final class ChatSession {
        final String id;
        final List<ChatMessage> messages = new ArrayList<>();
        long updatedAt;
        int modelIndex;

        ChatSession(String id) {
            this.id = id;
        }
    }
}
