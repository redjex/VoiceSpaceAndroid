package com.voicespace.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import java.util.Collections;

/** Debug-only, unauthenticated UI preview. No auth tokens, real recordings, or account access. */
public final class WorkspacePreviewActivity extends Activity {
    RecordingsView workspace;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF111214);
        getWindow().setNavigationBarColor(0xFF111214);
        workspace = new RecordingsView(this, "Предпросмотр · без входа", new RecordingsView.Actions() {
            private void explain() {
                new AlertDialog.Builder(WorkspacePreviewActivity.this).setTitle("Предпросмотр интерфейса")
                        .setMessage("Для работы с записями войдите в аккаунт. Этот экран не создаёт сессию и не обращается к вашим данным.")
                        .setPositiveButton("Понятно", null).show();
            }
            @Override public void record() { explain(); }
            @Override public void importAudio() { explain(); }
            @Override public void signOut() { explain(); }
            @Override public void openRecording(String id) { explain(); }
            @Override public void playRecording(String id, long position) { explain(); }
            @Override public void transcribe(String id) { explain(); }
            @Override public void models() { explain(); }
        });
        workspace.render(Collections.emptyList(), false, 0, 0);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            workspace.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        } else workspace.setFitsSystemWindows(true);
        setContentView(workspace);
    }
}
