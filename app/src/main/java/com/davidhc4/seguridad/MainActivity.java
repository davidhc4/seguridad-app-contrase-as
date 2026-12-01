package com.davidhc4.seguridad;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Private, local password vault UI. Views are built in code to keep the app dependency-free. */
public class MainActivity extends Activity {
    private static final String UPDATE_FRAGMENT_TAG = "release_update_worker";
    private static final int INSTALL_SETTINGS_REQUEST = 7702;
    private final int ink = Color.rgb(27, 43, 40), muted = Color.rgb(111, 129, 122), green = Color.rgb(25, 106, 78),
            paper = Color.rgb(246, 248, 244), line = Color.rgb(222, 230, 222);
    private Vault vault;
    private DeviceAuth deviceAuth;
    private LinearLayout root, list;
    private EditText search;
    private boolean unlocked = false, authInProgress = false, lockOnResume = false;
    private String query = "";
    private final List<AlertDialog> secretDialogs = new ArrayList<>();
    private final List<AlertDialog> activeDialogs = new ArrayList<>();
    private final List<EditText> sensitiveFields = new ArrayList<>();
    private UpdateFragment updateFragment;
    private boolean activityResumed;
    private boolean pendingInstallAfterSettings;
    private boolean installerLaunched;
    private String pendingInstallPath;
    private int lastUpdateState;
    private AlertDialog updateProgress;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        deviceAuth = new DeviceAuth(this);
        if (state != null) {
            pendingInstallAfterSettings = state.getBoolean("pending_install_after_settings", false);
            installerLaunched = state.getBoolean("installer_launched", false);
            pendingInstallPath = state.getString("pending_install_path");
        }
        Fragment existingWorker = getFragmentManager().findFragmentByTag(UPDATE_FRAGMENT_TAG);
        if (existingWorker == null) {
            updateFragment = new UpdateFragment();
            getFragmentManager().beginTransaction().add(updateFragment, UPDATE_FRAGMENT_TAG).commit();
        } else updateFragment = (UpdateFragment) existingWorker;
        if (!DeviceAuth.hasSecureLock(this)) { showNoLock(); return; }
        if (vault == null) vault = new Vault(this);
        showLocked();
    }

    @Override protected void onResume() {
        super.onResume();
        activityResumed = true;
        if (updateFragment == null) updateFragment = (UpdateFragment) getFragmentManager().findFragmentByTag(UPDATE_FRAGMENT_TAG);
        if (updateFragment != null && !pendingInstallAfterSettings && !installerLaunched) updateFragment.dispatchPending();
        if (!DeviceAuth.hasSecureLock(this)) { unlocked = false; showNoLock(); }
        else if (vault == null) { vault = new Vault(this); showLocked(); }
        else if (lockOnResume && !authInProgress) { lockOnResume = false; unlocked = false; showLocked(); }
    }

    @Override protected void onPause() {
        activityResumed = false;
        super.onPause();
        if (unlocked && !authInProgress) {
            unlocked = false;
            lockOnResume = true;
            query = "";
            for (EditText field : sensitiveFields) field.setText("");
            sensitiveFields.clear();
            for (AlertDialog dialog : new ArrayList<>(secretDialogs)) if (dialog.isShowing()) dialog.dismiss();
            secretDialogs.clear();
            if (list != null) list.removeAllViews();
        }
        for (AlertDialog dialog : new ArrayList<>(activeDialogs)) if (dialog.isShowing()) dialog.dismiss();
        activeDialogs.clear();
        lastUpdateState = 0;
        updateProgress = null;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("pending_install_after_settings", pendingInstallAfterSettings);
        out.putBoolean("installer_launched", installerLaunched);
        out.putString("pending_install_path", pendingInstallPath);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (deviceAuth != null && deviceAuth.onActivityResult(req, res)) authInProgress = false;
        if (req == INSTALL_SETTINGS_REQUEST && pendingInstallAfterSettings) {
            pendingInstallAfterSettings = false;
            if (Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) installDownloadedApk();
            else {
                pendingInstallPath = null;
                if (updateFragment != null) updateFragment.clearStatus();
                Toast.makeText(this, "No se concedió permiso para solicitar la instalación.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showNoLock() {
        base();
        root.setGravity(Gravity.CENTER);
        TextView icon = label("🔒", 42, ink, true); icon.setGravity(Gravity.CENTER); root.addView(icon);
        addSpace(root, 14); addText(root, "Protege tu dispositivo primero", 24, ink, true, Gravity.CENTER);
        addText(root, "Seguridad necesita un PIN, patrón o contraseña de bloqueo de pantalla para guardar tus claves de forma segura.", 16, muted, false, Gravity.CENTER);
        addSpace(root, 20); button(root, "Abrir ajustes de seguridad", green, () -> startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)));
        addSpace(root, 12); button(root, "Buscar actualizaciones", Color.WHITE, this::checkForUpdates);
    }

    private void showLocked() {
        base(); root.setGravity(Gravity.CENTER);
        TextView emblem = label("S", 25, Color.WHITE, true); emblem.setGravity(Gravity.CENTER); emblem.setBackground(circle(green));
        LinearLayout badge = new LinearLayout(this); badge.setGravity(Gravity.CENTER); badge.addView(emblem, new LinearLayout.LayoutParams(64,64)); root.addView(badge);
        addSpace(root, 22); addText(root, "Seguridad", 32, ink, true, Gravity.CENTER);
        addSpace(root, 35); button(root, "Desbloquear con biometría", green, () -> authenticate());
        addSpace(root, 12); button(root, "Usar PIN o patrón", Color.WHITE, () -> credentialAuth());
        addSpace(root, 12); button(root, "Buscar actualizaciones", Color.WHITE, this::checkForUpdates);
    }

    private void authenticate() {
        authInProgress = true;
        deviceAuth.authenticate(ok -> { authInProgress = false; if (ok) { unlocked = true; lockOnResume = false; showVault(); }
            else showLocked(); });
    }
    private void credentialAuth() {
        if (!DeviceAuth.hasSecureLock(this)) { showNoLock(); return; }
        try { deviceAuth.requestDeviceCredential(ok -> { authInProgress = false; if(ok){unlocked=true;lockOnResume=false;showVault();}else showLocked(); }); authInProgress=true; }
        catch (Exception e) { authInProgress=false; Toast.makeText(this,"No se pudo abrir la verificación del dispositivo",Toast.LENGTH_SHORT).show(); }
    }

    private void showVault() {
        if (!unlocked) { showLocked(); return; }
        base(); root.setGravity(Gravity.TOP);
        LinearLayout top = row(); top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this); titles.setOrientation(LinearLayout.VERTICAL);
        addText(titles,"Seguridad",27,ink,true,Gravity.START);
        top.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
        TextView add = pill("+ Nueva clave",green,Color.WHITE); add.setOnClickListener(v->editEntry(null)); top.addView(add);
        root.addView(top); addSpace(root,20);
        search = new EditText(this); search.setSingleLine(true); search.setHint("Buscar sitio, cuenta o usuario"); search.setTextSize(15);
        search.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); search.setBackground(round(Color.WHITE,14,line));
        search.setSaveEnabled(false);
        search.setPadding(16,12,16,12); search.setText(query); root.addView(search,new LinearLayout.LayoutParams(-1,-2));
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){} public void onTextChanged(CharSequence s,int st,int before,int count){query=s.toString();populate();} public void afterTextChanged(android.text.Editable e){}});
        addSpace(root,12);
        ScrollView scroll=new ScrollView(this); list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); scroll.setFillViewport(true); scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout footer=row(); footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView gen=pill("Generar contraseña",Color.WHITE,green); gen.setOnClickListener(v->generatePassword()); footer.addView(gen,new LinearLayout.LayoutParams(0,-2,1));
        TextView autofill=pill("Activar Autorrelleno",Color.WHITE,green); autofill.setOnClickListener(v->enableAutofill());
        LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(0,-2,1); fp.leftMargin=dp(8); footer.addView(autofill,fp);
        root.addView(footer); populate();
        addSpace(root, 8); button(root, "Buscar actualizaciones", Color.WHITE, this::checkForUpdates);
    }

    private void populate() {
        if(list==null || vault==null) return;
        list.removeAllViews(); List<Vault.Entry> entries;
        try { entries=vault.list(); } catch(Exception e){ addText(list,"No se pudieron cargar las claves.",15,muted,false,Gravity.CENTER); return; }
        int shown=0; String q=query.toLowerCase(Locale.ROOT).trim();
        for(Vault.Entry entry:entries) {
            if(!q.isEmpty() && !(entry.label.toLowerCase(Locale.ROOT).contains(q)||entry.username.toLowerCase(Locale.ROOT).contains(q))) continue;
            shown++; LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(16),dp(14),dp(16),dp(14)); card.setBackground(round(Color.WHITE,dp(16),line));
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2); cp.bottomMargin=dp(10); list.addView(card,cp);
            LinearLayout head=row(); TextView name=label(entry.label,18,ink,true); head.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            TextView more=pill("•••",paper,ink); more.setOnClickListener(v->entryMenu(entry)); head.addView(more); card.addView(head);
            addText(card,entry.username,14,ink,false,Gravity.START);
            Button reveal=new Button(this); reveal.setText("Mostrar contraseña"); reveal.setAllCaps(false); reveal.setTextColor(green); reveal.setBackgroundColor(Color.TRANSPARENT); card.addView(reveal);
            final boolean[] visible = {false};
            reveal.setOnClickListener(v -> { visible[0] = !visible[0]; reveal.setText(visible[0] ? entry.password : "Mostrar contraseña"); });
        }
        if(shown==0) addText(list,q.isEmpty()?"Aún no tienes claves guardadas.\nAñade tu primera cuenta para empezar.":"No hay resultados para esta búsqueda.",16,muted,false,Gravity.CENTER);
    }

    private void entryMenu(Vault.Entry e) {
        if (!unlocked) return;
        String[] options={"Editar","Eliminar"};
        AlertDialog menu=new AlertDialog.Builder(this).setTitle(e.label).setItems(options,(d,w)->{
            if (!unlocked) return;
            if(w==0) editEntry(e);
            else {
                AlertDialog confirm=new AlertDialog.Builder(this).setTitle("¿Eliminar esta clave?")
                    .setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(x,y)->{
                        if (!unlocked) return;
                        try{vault.delete(e.id);populate();}catch(Exception ex){Toast.makeText(this,"No se pudo eliminar la clave",Toast.LENGTH_SHORT).show();}
                    }).create();
                trackDialog(confirm);confirm.show();
            }
        }).create();
        trackDialog(menu);menu.show();
    }

    private void editEntry(Vault.Entry original) { editEntry(original, null); }

    private void editEntry(Vault.Entry original, String generatedPassword) {
        LinearLayout form=new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(22),dp(8),dp(22),0);
        EditText title=field("Nombre (por ejemplo, Correo)",original==null?"":original.label,false);
        EditText user=field("Usuario o correo",original==null?"":original.username,false);
        EditText pass=field("Contraseña",generatedPassword != null ? generatedPassword : original==null?"":original.password,true);
        form.addView(title); form.addView(user); form.addView(pass);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(original==null?"Nueva clave":"Editar clave").setView(form)
                .setNegativeButton("Cancelar",null).setPositiveButton("Guardar",null).create();
        dialog.setOnShowListener(x->{
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            form.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            sensitiveFields.add(pass); secretDialogs.add(dialog);
            dialog.getButton(-1).setOnClickListener(v->{
            if(title.getText().toString().trim().isEmpty() || pass.getText().length()==0){title.setError("Indica un nombre");return;}
            if (!unlocked) return;
            Vault.Entry entry=original==null?new Vault.Entry(null,title.getText().toString().trim(),"",user.getText().toString(),pass.getText().toString()):new Vault.Entry(original.id,title.getText().toString().trim(),original.origin,user.getText().toString(),pass.getText().toString());
            try {vault.save(entry);dialog.dismiss();populate();}catch(Exception e){Toast.makeText(this,"No se pudo guardar la clave",Toast.LENGTH_SHORT).show();}
            });
        });
        dialog.setOnDismissListener(d -> { pass.setText(""); sensitiveFields.remove(pass); secretDialogs.remove(dialog); activeDialogs.remove(dialog); });
        activeDialogs.add(dialog);
        dialog.show();
    }

    private void generatePassword() {
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(22),dp(8),dp(22),0);
        SeekBar size=new SeekBar(this);size.setMax(48);size.setProgress(16);TextView value=label("Longitud: 24",14,muted,false);
        EditText generated=field("Contraseña generada",PasswordGenerator.generate(24),true);box.addView(value);box.addView(size);box.addView(generated);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean u){int length=p+8;value.setText("Longitud: "+length);generated.setText(PasswordGenerator.generate(length));}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        AlertDialog generator=new AlertDialog.Builder(this).setTitle("Generador seguro").setView(box).setNegativeButton("Cerrar",null).setPositiveButton("Usar en una clave",(d,w)->editEntry(null, generated.getText().toString())).setNeutralButton("Regenerar",null).create();
        generator.setOnShowListener(v->{generator.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);sensitiveFields.add(generated);secretDialogs.add(generator);generator.getButton(-3).setOnClickListener(w->generated.setText(PasswordGenerator.generate(size.getProgress()+8)));});
        generator.setOnDismissListener(d->{generated.setText("");sensitiveFields.remove(generated);secretDialogs.remove(generator);activeDialogs.remove(generator);});
        activeDialogs.add(generator);
        generator.show();
    }

    private void enableAutofill() {
        if(android.os.Build.VERSION.SDK_INT<26){Toast.makeText(this,"Autorrelleno requiere Android 8 o posterior.",Toast.LENGTH_SHORT).show();return;}
        try {Intent i=new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);i.setData(android.net.Uri.parse("package:"+getPackageName()));startActivity(i);}
        catch(Exception e){new AlertDialog.Builder(this).setTitle("Activar autorrelleno").setMessage("Abre Ajustes > Contraseñas y autorrelleno y elige Seguridad como servicio. Android puede no ofrecer el acceso directo en este dispositivo.").setPositiveButton("Abrir ajustes",(d,w)->startActivity(new Intent(Settings.ACTION_SETTINGS))).setNegativeButton("Cerrar",null).show();}
    }

    private void checkForUpdates() {
        installerLaunched = false;
        if (updateFragment == null) updateFragment = (UpdateFragment) getFragmentManager().findFragmentByTag(UPDATE_FRAGMENT_TAG);
        if (updateFragment == null) { Toast.makeText(this,"No se pudo iniciar la búsqueda.",Toast.LENGTH_SHORT).show(); return; }
        updateFragment.checkForUpdates();
    }

    private void onUpdateState(int state, ReleaseUpdater.Release release, File apk, String error) {
        if (!activityResumed || isFinishing()) return;
        if (lastUpdateState == state) return;
        lastUpdateState = state;
        if (updateProgress != null && updateProgress.isShowing()) updateProgress.dismiss();
        updateProgress = null;
        switch (state) {
            case UpdateFragment.CHECKING:
                showUpdateProgress("Buscando actualizaciones…");
                break;
            case UpdateFragment.CURRENT:
                showUpdateMessage("No hay actualizaciones nuevas.");
                updateFragment.clearStatus();
                break;
            case UpdateFragment.AVAILABLE:
                AlertDialog available = new AlertDialog.Builder(this)
                        .setTitle("Versión " + release.versionName + " disponible")
                        .setMessage("¿Quieres descargar esta actualización de Seguridad?")
                        .setNegativeButton("Ahora no", (d,w) -> updateFragment.clearIfState(UpdateFragment.AVAILABLE))
                        .setPositiveButton("Descargar", (d,w) -> updateFragment.download())
                        .create();
                available.setOnCancelListener(d -> updateFragment.clearIfState(UpdateFragment.AVAILABLE));
                trackUpdateDialog(available); available.show();
                break;
            case UpdateFragment.DOWNLOADING:
                showUpdateProgress("Descargando y verificando la actualización…");
                break;
            case UpdateFragment.DOWNLOADED:
                AlertDialog ready = new AlertDialog.Builder(this)
                        .setTitle("Actualización verificada")
                        .setMessage("Android abrirá el instalador para que confirmes la instalación.")
                        .setNegativeButton("Cancelar", (d,w) -> updateFragment.clearIfState(UpdateFragment.DOWNLOADED))
                        .setPositiveButton("Continuar", (d,w) -> beginInstall(apk))
                        .create();
                ready.setOnCancelListener(d -> updateFragment.clearIfState(UpdateFragment.DOWNLOADED));
                trackUpdateDialog(ready); ready.show();
                break;
            case UpdateFragment.FAILED:
                showUpdateMessage(error == null || error.isEmpty()
                        ? "No se pudo completar la actualización. Inténtalo de nuevo más tarde."
                        : "No se pudo completar la actualización: " + error);
                updateFragment.clearStatus();
                break;
            default:
                break;
        }
    }

    private void showUpdateProgress(String message) {
        LinearLayout body = new LinearLayout(this); body.setGravity(Gravity.CENTER_VERTICAL); body.setPadding(dp(20),dp(18),dp(20),dp(18));
        ProgressBar spinner = new ProgressBar(this); body.addView(spinner,new LinearLayout.LayoutParams(dp(36),dp(36)));
        TextView text = label(message,15,ink,false); text.setPadding(dp(16),0,0,0); body.addView(text);
        updateProgress = new AlertDialog.Builder(this).setView(body).setCancelable(false).create();
        trackDialog(updateProgress); updateProgress.show();
    }

    private void showUpdateMessage(String message) {
        AlertDialog dialog = new AlertDialog.Builder(this).setMessage(message).setPositiveButton("Aceptar",null).create();
        trackDialog(dialog); dialog.show();
    }

    private void trackUpdateDialog(AlertDialog dialog) {
        activeDialogs.add(dialog);
        dialog.setOnDismissListener(d -> activeDialogs.remove(dialog));
    }

    private void beginInstall(File apk) {
        if (apk == null || !apk.isFile()) { showUpdateMessage("El archivo verificado ya no está disponible. Busca la actualización de nuevo."); return; }
        try {
            VerifiedApkProvider.approveAndGetUri(this, apk);
            pendingInstallPath = apk.getAbsolutePath();
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                pendingInstallAfterSettings = true;
                Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(settings, INSTALL_SETTINGS_REQUEST);
                return;
            }
            installDownloadedApk();
        } catch (Exception e) {
            pendingInstallAfterSettings = false;
            showUpdateMessage("No se pudo abrir la instalación. Comprueba los ajustes de instalación de Android.");
        }
    }

    private void installDownloadedApk() {
        if (pendingInstallPath == null) return;
        try {
            File apk = new File(pendingInstallPath);
            Uri uri = VerifiedApkProvider.approveAndGetUri(this, apk);
            Intent installer = new Intent(Intent.ACTION_VIEW);
            installer.setDataAndType(uri, "application/vnd.android.package-archive");
            installer.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ResolveInfo target = getPackageManager().resolveActivity(installer,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY | android.content.pm.PackageManager.MATCH_SYSTEM_ONLY);
            if (target == null || target.activityInfo == null) throw new ActivityNotFoundException();
            installer.setPackage(target.activityInfo.packageName);
            startActivity(installer);
            pendingInstallPath = null;
            installerLaunched = true;
        } catch (ActivityNotFoundException e) {
            showUpdateMessage("No hay un instalador de paquetes disponible en este dispositivo.");
        } catch (Exception e) {
            showUpdateMessage("No se pudo abrir el instalador de Android.");
        }
    }

    public static final class UpdateFragment extends Fragment {
        static final int IDLE=0, CHECKING=1, CURRENT=2, AVAILABLE=3, DOWNLOADING=4, DOWNLOADED=5, FAILED=6;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private final ExecutorService executor = Executors.newSingleThreadExecutor();
        private volatile MainActivity listener;
        private volatile int state = IDLE;
        private volatile boolean busy;
        private volatile ReleaseUpdater.Release release;
        private volatile File apk;
        private volatile String error;

        @Override public void onCreate(Bundle state) {
            super.onCreate(state);
            setRetainInstance(true);
        }

        @Override public void onAttach(Context context) {
            super.onAttach(context);
            if (context instanceof MainActivity) listener = (MainActivity) context;
        }

        @Override public void onDetach() { listener = null; super.onDetach(); }

        @Override public void onDestroy() {
            executor.shutdownNow();
            super.onDestroy();
        }

        void checkForUpdates() {
            if (busy) return;
            Context context = getActivity();
            if (context == null) return;
            Context app = context.getApplicationContext();
            release = null; apk = null; error = null; busy = true;
            setState(CHECKING);
            executor.execute(() -> {
                try {
                    ReleaseUpdater.Release found = new ReleaseUpdater(app).checkForUpdate();
                    release = found;
                    busy = false;
                    setState(found == null ? CURRENT : AVAILABLE);
                } catch (Exception e) {
                    error = messageFor(e, false);
                    busy = false;
                    setState(FAILED);
                }
            });
        }

        void download() {
            if (busy || release == null) return;
            Context context = getActivity();
            if (context == null) return;
            Context app = context.getApplicationContext();
            ReleaseUpdater.Release target = release;
            busy = true; error = null;
            setState(DOWNLOADING);
            executor.execute(() -> {
                try {
                    apk = new ReleaseUpdater(app).download(target);
                    busy = false;
                    setState(DOWNLOADED);
                } catch (Exception e) {
                    error = messageFor(e, true);
                    busy = false;
                    setState(FAILED);
                }
            });
        }

        private String messageFor(Exception e, boolean download) {
            if (e instanceof SecurityException) return "El paquete descargado no superó la verificación.";
            return download ? "No se pudo descargar la actualización. Comprueba la conexión e inténtalo otra vez."
                    : "No se pudo consultar GitHub Releases. Comprueba la conexión e inténtalo otra vez.";
        }

        private void setState(int newState) {
            state = newState;
            ReleaseUpdater.Release currentRelease = release;
            File currentApk = apk;
            String currentError = error;
            mainHandler.post(() -> {
                MainActivity current = listener;
                if (current != null && state == newState) current.onUpdateState(newState,currentRelease,currentApk,currentError);
            });
        }

        void dispatchPending() {
            MainActivity current = listener;
            if (current != null && state != IDLE)
                current.onUpdateState(state,release,apk,error);
        }

        void clearIfState(int expected) {
            if (state == expected && !busy) clearStatus();
        }

        void clearStatus() {
            if (busy) return;
            state=IDLE; release=null; apk=null; error=null;
        }
    }

    private void base(){
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(22),dp(20),dp(22),dp(18));
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        root.setBackgroundColor(paper);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left, top, right, bottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                left=bars.left;top=bars.top;right=bars.right;bottom=bars.bottom;
            } else { left=insets.getSystemWindowInsetLeft();top=insets.getSystemWindowInsetTop();right=insets.getSystemWindowInsetRight();bottom=insets.getSystemWindowInsetBottom(); }
            view.setPadding(dp(22)+left,dp(20)+top,dp(22)+right,dp(18)+bottom);
            return insets;
        });
        setContentView(root);root.requestApplyInsets();list=null;
    }
    private void trackDialog(AlertDialog dialog){
        activeDialogs.add(dialog);
        dialog.setOnDismissListener(d -> activeDialogs.remove(dialog));
    }
    private int dp(int value){ return (int)(value * getResources().getDisplayMetrics().density + 0.5f); }
    private EditText field(String hint,String text,boolean secret){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(text);e.setTextSize(15);int safe=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;e.setInputType(secret?safe|InputType.TYPE_TEXT_VARIATION_PASSWORD:safe);e.setImeOptions(e.getImeOptions()|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);e.setSaveEnabled(false);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);e.setLayoutParams(p);return e;}
    private LinearLayout row(){LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.HORIZONTAL);return r;}
    private TextView pill(String t,int bg,int fg){TextView v=label(t,14,fg,true);v.setGravity(Gravity.CENTER);v.setPadding(14,11,14,11);v.setBackground(round(bg,22,bg==Color.WHITE?line:bg));v.setClickable(true);return v;}
    private void button(LinearLayout parent,String text,int color,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(16);b.setTextColor(color==Color.WHITE?ink:Color.WHITE);b.setBackground(round(color,14,color));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=6;parent.addView(b,p);b.setOnClickListener(v->action.run());}
    private void addText(LinearLayout p,String s,int size,int color,boolean bold,int gravity){TextView t=label(s,size,color,bold);t.setGravity(gravity);t.setPadding(0,4,0,5);p.addView(t,new LinearLayout.LayoutParams(-1,-2));}
    private TextView label(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private void addSpace(LinearLayout p,int h){View v=new View(this);p.addView(v,new LinearLayout.LayoutParams(1,h));}
    private GradientDrawable round(int color,int radius,int stroke){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);if(stroke!=color)d.setStroke(1,stroke);return d;}
    private GradientDrawable circle(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setShape(GradientDrawable.OVAL);return d;}
}
