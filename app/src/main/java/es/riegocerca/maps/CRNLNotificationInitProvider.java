package es.riegocerca.maps;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import java.util.HashSet;
import java.util.Set;

/** Avisos locales: solo con la app visible, sin Cloud Functions ni plan Blaze. */
public final class CRNLNotificationInitProvider extends ContentProvider {
    private static final String CHANNEL = "crnl_nuevas_incidencias_v1";
    private static final int PERMISSION_REQUEST = 4512;
    private Activity visible;
    private ListenerRegistration incidents;
    private FirebaseAuth.AuthStateListener authListener;
    private int generation;
    private boolean firstSnapshot;
    private final Set<String> seen = new HashSet<>();
    private boolean askedPermission;

    @Override public boolean onCreate() {
        Context context = getContext();
        if (context == null) return false;
        Application app = (Application) context.getApplicationContext();
        createChannel(app);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                if (!(a instanceof MainActivity)) return;
                visible = a;
                startWatching(a);
            }
            @Override public void onActivityPaused(Activity a) {
                if (visible == a) { visible = null; stopWatching(); }
            }
            @Override public void onActivityCreated(Activity a, android.os.Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
        return true;
    }

    private void createChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Nuevas incidencias Nova Limia", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Avisos para el administrador principal");
        channel.enableVibration(true);
        channel.setSound(Settings.System.DEFAULT_NOTIFICATION_URI,
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
        ((NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(channel);
    }

    private void startWatching(Activity a) {
        stopWatching();
        final int token = generation;
        FirebaseAuth auth = FirebaseAuth.getInstance();
        authListener = state -> {
            if (token != generation || visible != a) return;
            if (incidents != null) { incidents.remove(); incidents = null; }
            firstSnapshot = true;
            seen.clear();
            FirebaseUser user = state.getCurrentUser();
            if (user == null || user.isAnonymous()) return;
            FirebaseFirestore.getInstance().collection("admins").document(user.getUid()).get()
                    .addOnSuccessListener(admin -> {
                        if (token != generation || visible != a ||
                                FirebaseAuth.getInstance().getCurrentUser() == null ||
                                !user.getUid().equals(FirebaseAuth.getInstance().getCurrentUser().getUid())) return;
                        if (!Boolean.TRUE.equals(admin.getBoolean("active")) || !"principal".equals(admin.getString("role"))) return;
                        askNotificationPermission(a);
                        incidents = FirebaseFirestore.getInstance().collection("incidencias")
                                .orderBy("createdAt", Query.Direction.DESCENDING).limit(100)
                                .addSnapshotListener((snapshot, error) -> {
                                    if (token != generation || visible != a || error != null || snapshot == null) return;
                                    // Nunca avisar por incidencias antiguas en la primera lectura.
                                    if (firstSnapshot) {
                                        firstSnapshot = false;
                                        for (com.google.firebase.firestore.DocumentSnapshot d : snapshot.getDocuments()) seen.add(d.getId());
                                        return;
                                    }
                                    for (DocumentChange change : snapshot.getDocumentChanges()) {
                                        if (change.getType() != DocumentChange.Type.ADDED) continue;
                                        com.google.firebase.firestore.DocumentSnapshot doc = change.getDocument();
                                        if (!seen.add(doc.getId())) continue;
                                        if (!"pendiente".equals(doc.getString("status"))) continue;
                                        notifyNew(a, doc.getId(), doc.getString("elemento"));
                                    }
                                });
                    });
        };
        auth.addAuthStateListener(authListener);
    }

    private void stopWatching() {
        generation++;
        if (incidents != null) { incidents.remove(); incidents = null; }
        if (authListener != null) { FirebaseAuth.getInstance().removeAuthStateListener(authListener); authListener = null; }
        firstSnapshot = true;
        seen.clear();
    }

    private void askNotificationPermission(Activity a) {
        if (Build.VERSION.SDK_INT >= 33 && !askedPermission &&
                a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            askedPermission = true;
            a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, PERMISSION_REQUEST);
        }
    }

    private void notifyNew(Activity a, String id, String element) {
        if (Build.VERSION.SDK_INT >= 33 &&
                a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return;
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("novalimia://incidencia/" + Uri.encode(id)), a, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(a, id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        android.app.Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new android.app.Notification.Builder(a, CHANNEL) : new android.app.Notification.Builder(a);
        builder.setSmallIcon(R.mipmap.ic_crnl_arqueta_unico)
                .setContentTitle("Nova Limia: nueva incidencia")
                .setContentText("Elemento: " + (element == null ? "Sin indicar" : element))
                .setContentIntent(pending).setAutoCancel(true);
        if (Build.VERSION.SDK_INT < 26) builder.setDefaults(android.app.Notification.DEFAULT_ALL).setPriority(android.app.Notification.PRIORITY_HIGH);
        ((NotificationManager)a.getSystemService(Context.NOTIFICATION_SERVICE)).notify(id.hashCode(), builder.build());
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
