package com.voicespace.app;

import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Browser OIDC coordinator; local session opens immediately, server sync runs in background. */
final class AuthController {
    interface Listener {
        void openBrowser(String url);
        void busy(boolean busy);
        void waiting();
        void signedIn(JSONObject user);
        void signedOut();
        void error(String code);
    }
    private final AuthClient client;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean resumed, destroyed, running;
    private int generation;
    private String verifiedToken;
    private JSONObject verifiedUser;
    private static String handoffToken, handoffUser;
    private static long handoffDeadline;
    private final Runnable poll = this::restore;

    // Single-use, process-local handoff of a just-completed server check. Never persisted.
    void prepareHandoff() {
        synchronized (AuthController.class) {
            handoffToken = verifiedToken;
            handoffUser = verifiedUser == null ? null : verifiedUser.toString();
            handoffDeadline = android.os.SystemClock.elapsedRealtime() + 10000;
        }
    }
    private static synchronized JSONObject consumeHandoff(String token) throws Exception {
        String user = token.equals(handoffToken)
                && android.os.SystemClock.elapsedRealtime() < handoffDeadline ? handoffUser : null;
        handoffToken = handoffUser = null;
        return user == null ? null : new JSONObject(user);
    }
    private static synchronized void clearHandoff() { handoffToken = handoffUser = null; }

    AuthController(AuthClient client, Listener listener) { this.client = client; this.listener = listener; }
    static JSONObject loadLocal(AuthClient client) {
        try { return client.load(); }
        catch (Exception unreadable) { client.clear(); return new JSONObject(); }
    }
    static boolean hasPendingAuth(JSONObject state) {
        return state != null && state.has("requestId") && state.optLong("expires") > System.currentTimeMillis();
    }
    static boolean hasToken(JSONObject state) {
        return state != null && !state.optString("token").isEmpty();
    }
    static JSONObject cachedUser(JSONObject state) {
        return state == null ? null : state.optJSONObject("user");
    }
    void resume() { resumed = true; restore(); }
    void pause() { resumed = false; main.removeCallbacks(poll); }
    void destroy() { destroyed = true; pause(); worker.shutdownNow(); }
    void syncInBackground() {
        if (destroyed || BuildConfig.AUTH_BASE_URL.isEmpty()) return;
        int version = generation;
        worker.execute(() -> {
            try {
                JSONObject state = loadLocal(client);
                if (!hasToken(state)) return;
                String token = state.getString("token");
                JSONObject handedOff = consumeHandoff(token);
                JSONObject user = handedOff != null ? handedOff
                        : client.request("/me", null, token).getJSONObject("user");
                state.put("user", user);
                client.save(state);
                main.post(() -> {
                    if (destroyed || version != generation) return;
                    verifiedToken = token; verifiedUser = user;
                    listener.signedIn(user);
                });
            } catch (AuthClient.AuthError error) {
                if ("unauthorized".equals(error.getMessage())) {
                    client.clear();
                    main.post(() -> {
                        if (destroyed || version != generation) return;
                        verifiedToken = null; verifiedUser = null;
                        listener.signedOut();
                    });
                }
            } catch (Exception ignored) { /* Offline or transient failure: keep local session. */ }
        });
    }
    interface Work { Runnable run() throws Exception; }
    private void execute(Work work) {
        if (running || destroyed) return;
        running = true;
        listener.busy(true);
        int version = generation;
        worker.execute(() -> {
            Runnable result;
            try { result = work.run(); }
            catch (Exception error) {
                String code = error instanceof AuthClient.AuthError ? error.getMessage() : "network_error";
                result = () -> listener.error(code);
            }
            Runnable completion = result;
            main.post(() -> {
                running = false;
                if (destroyed || version != generation) return;
                listener.busy(false);
                completion.run();
            });
        });
    }
    void begin(String provider) {
        if (BuildConfig.AUTH_BASE_URL.isEmpty()) { listener.error("provider_not_configured"); return; }
        execute(() -> {
            String verifier = AuthClient.random();
            JSONObject response = client.request("/auth/start", new JSONObject().put("provider", provider)
                    .put("challenge", AuthClient.challenge(verifier)), null);
            client.save(new JSONObject().put("requestId", response.getString("requestId"))
                    .put("verifier", verifier).put("expires", System.currentTimeMillis() + 600000));
            return () -> listener.openBrowser(response.optString("authorizationUrl"));
        });
    }
    void retry(String provider) {
        // A failed network request must not discard a browser approval or an existing session.
        execute(() -> {
            JSONObject state = client.load();
            return state.has("requestId") || state.has("token")
                    ? this::restore : () -> begin(provider);
        });
    }
    void restore() {
        if (!resumed || BuildConfig.AUTH_BASE_URL.isEmpty()) return;
        execute(() -> {
            JSONObject state;
            try { state = client.load(); }
            catch (Exception unreadable) { client.clear(); throw new AuthClient.AuthError("storage_error"); }
            if (state.has("requestId")) {
                if (state.optLong("expires") <= System.currentTimeMillis()) {
                    client.clear(); throw new AuthClient.AuthError("expired");
                }
                JSONObject result;
                try {
                    result = client.request("/auth/exchange", new JSONObject()
                            .put("requestId", state.getString("requestId")).put("verifier", state.getString("verifier")), null);
                } catch (AuthClient.AuthError error) {
                    if (!"rate_limited".equals(error.getMessage())) client.clear();
                    throw error;
                }
                if (!result.has("token")) return () -> {
                    if (resumed) {
                        listener.waiting();
                        main.postDelayed(poll, 2000);
                    }
                };
                state = new JSONObject().put("token", result.getString("token"));
                JSONObject exchangedUser = result.optJSONObject("user");
                if (exchangedUser != null && !exchangedUser.optString("id").isEmpty()) {
                    state.put("user", exchangedUser);
                    client.save(state);
                    String token = state.getString("token");
                    return () -> {
                        verifiedToken = token; verifiedUser = exchangedUser;
                        listener.signedIn(exchangedUser);
                    };
                }
                client.save(state);
            }
            if (!state.has("token")) return listener::signedOut;
            try {
                String token = state.getString("token");
                JSONObject handedOff = consumeHandoff(token);
                JSONObject user = handedOff != null ? handedOff
                        : client.request("/me", null, token).getJSONObject("user");
                state.put("user", user);
                client.save(state);
                return () -> {
                    verifiedToken = token; verifiedUser = user;
                    listener.signedIn(user);
                };
            } catch (AuthClient.AuthError error) {
                if ("unauthorized".equals(error.getMessage())) client.clear();
                throw error;
            }
        });
    }
    void cancel() {
        clearHandoff(); verifiedToken = null; verifiedUser = null;
        // Work is serial: queued clear wins even if an exchange is in progress.
        generation++;
        main.removeCallbacks(poll);
        worker.execute(() -> {
            try {
                JSONObject state = client.load();
                if (state.has("requestId")) client.request("/auth/cancel", new JSONObject()
                        .put("requestId", state.getString("requestId")).put("verifier", state.getString("verifier")), null);
                if (state.has("token")) client.request("/auth/logout", new JSONObject(), state.getString("token"));
            } catch (Exception ignored) { /* Local cancellation must work offline; server requests expire. */ }
            finally { client.clear(); }
        });
        listener.busy(false);
        listener.signedOut();
    }
    void logout() {
        clearHandoff(); verifiedToken = null; verifiedUser = null;
        generation++;
        main.removeCallbacks(poll);
        worker.execute(() -> {
            try {
                JSONObject state = client.load();
                if (state.has("token") && !BuildConfig.AUTH_BASE_URL.isEmpty()) {
                    client.request("/auth/logout", new JSONObject(), state.getString("token"));
                }
            } catch (Exception ignored) { /* Local sign-out must work offline. */ }
            finally { client.clear(); }
            main.post(() -> { if (!destroyed) listener.signedOut(); });
        });
    }
}
