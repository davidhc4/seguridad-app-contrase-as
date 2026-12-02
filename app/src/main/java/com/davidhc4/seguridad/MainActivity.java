package com.davidhc4.seguridad;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.animation.ValueAnimator;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.PersistableBundle;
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
import java.text.DateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.HashMap;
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
    private static final int BACKUP_EXPORT_REQUEST = 7801;
    private static final int BACKUP_IMPORT_REQUEST = 7802;
    private static final int SCREEN_NO_LOCK=0, SCREEN_LOCKED=1, SCREEN_TABS=2;
    private static final int TAB_VAULT=0, TAB_SETTINGS=1;
    private ThemePalette palette;
    private Vault vault;
    private DeviceAuth deviceAuth;
    private LinearLayout root, content, list;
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
    private int screen = SCREEN_LOCKED;
    private int selectedTab = TAB_VAULT;
    private HorizontalSwipeHost tabHost;
    private View vaultTabView, settingsTabView;
    private View navVaultItem, navSettingsItem;
    private boolean promptAttemptedThisForeground;
    private TextView entryCount;
    private Uri pendingBackupUri;
    private int pendingBackupOperation;
    private LinearLayout filterChips;
    private String selectedCategory = "";
    private boolean favoritesOnly;

    @Override public void onCreate(Bundle state) {
        palette = ThemePalette.load(this);
        palette.applyTheme(this);
        super.onCreate(state);
        palette.applyWindow(this);
        ScreenshotPolicy.apply(this, false);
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
        applyScreenshotPolicy();
        if (updateFragment == null) updateFragment = (UpdateFragment) getFragmentManager().findFragmentByTag(UPDATE_FRAGMENT_TAG);
        if (!DeviceAuth.hasSecureLock(this)) { unlocked = false; showNoLock(); }
        else {
            if (vault == null) vault = new Vault(this);
            if (unlocked && screen == SCREEN_TABS) return;
            if (screen != SCREEN_LOCKED || lockOnResume) showLocked();
            lockOnResume = false;
            maybeAutoPrompt();
        }
    }

    @Override protected void onPause() {
        activityResumed = false;
        ScreenshotPolicy.apply(this, false);
        super.onPause();
        if(!authInProgress)promptAttemptedThisForeground=false;
        if (unlocked && !authInProgress) {
            unlocked = false;
            lockOnResume = true;
            query = "";
            for (EditText field : sensitiveFields) field.setText("");
            sensitiveFields.clear();
            for (AlertDialog dialog : new ArrayList<>(secretDialogs)) if (dialog.isShowing()) dialog.dismiss();
            secretDialogs.clear();
            if (list != null) list.removeAllViews();
            tabHost=null;vaultTabView=null;settingsTabView=null;navVaultItem=null;navSettingsItem=null;
            showLocked();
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
        if (req == BACKUP_EXPORT_REQUEST || req == BACKUP_IMPORT_REQUEST) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                pendingBackupOperation = req == BACKUP_EXPORT_REQUEST ? BACKUP_EXPORT_REQUEST : BACKUP_IMPORT_REQUEST;
                pendingBackupUri = data.getData();
                if (unlocked) resumePendingBackup();
            } else {
                clearPendingBackup();
            }
        }
    }

    @Override public void onBackPressed() {
        if (screen == SCREEN_TABS && selectedTab == TAB_SETTINGS) {
            selectTab(TAB_VAULT,true);
            return;
        }
        super.onBackPressed();
    }


    private void showNoLock() {
        ScreenshotPolicy.apply(this, false);
        screen = SCREEN_NO_LOCK;
        base();
        root.addView(contentScroll(),new LinearLayout.LayoutParams(-1,0,1));
        content.addView(brandHeader());
        addSpace(content, dp(44));
        View lock = iconBadge("lock");
        content.addView(lock, new LinearLayout.LayoutParams(dp(62),dp(62)));
        addSpace(content, dp(22));
        addText(content, "Protege el acceso", 29, palette.text, true, Gravity.START);
        addText(content, "Configura un bloqueo de pantalla para guardar y abrir tu bóveda.", 16, palette.muted, false, Gravity.START);
        addSpace(content, dp(24));
        LinearLayout secureCard = card();secureCard.setOrientation(LinearLayout.HORIZONTAL);secureCard.setGravity(Gravity.CENTER_VERTICAL);
        secureCard.addView(iconBadge("shield"),new LinearLayout.LayoutParams(dp(46),dp(46)));
        LinearLayout explanation=new LinearLayout(this); explanation.setOrientation(LinearLayout.VERTICAL);
        addText(explanation,"Bloqueo del dispositivo",15,palette.text,true,Gravity.START);
        addText(explanation,"PIN, patrón o contraseña",13,palette.muted,false,Gravity.START);
        LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(0,-2,1);ep.leftMargin=dp(14);secureCard.addView(explanation,ep);
        content.addView(secureCard,new LinearLayout.LayoutParams(-1,-2));
        addSpace(content, dp(18));
        button(content, "Abrir ajustes de seguridad", palette.accent, () -> startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)));
    }

    private void showSettings() {
        selectTab(TAB_SETTINGS,true);
    }

    private LinearLayout navBar() {
        LinearLayout bar=row();bar.setGravity(Gravity.CENTER);bar.setPadding(dp(6),dp(6),dp(6),dp(6));
        bar.setBackground(glass(dp(32), palette.surface, palette.border, true));bar.setElevation(dp(8));
        navVaultItem=navItem("key","Bóveda",TAB_VAULT,()->selectTab(TAB_VAULT,true));
        navSettingsItem=navItem("settings","Ajustes",TAB_SETTINGS,()->selectTab(TAB_SETTINGS,true));
        bar.addView(navVaultItem,new LinearLayout.LayoutParams(0,dp(54),1));
        bar.addView(navSettingsItem,new LinearLayout.LayoutParams(0,dp(54),1));
        return bar;
    }

    private View navItem(String icon,String text,int tab,Runnable action) {
        LinearLayout item=row();item.setGravity(Gravity.CENTER);item.setClickable(true);item.setFocusable(true);
        item.setTag(tab);item.setBackground(round(Color.TRANSPARENT,dp(24),Color.TRANSPARENT));
        IconView glyph=new IconView(this,icon,palette.muted);item.addView(glyph,new LinearLayout.LayoutParams(dp(20),dp(20)));
        TextView label=label(text,14,palette.muted,false);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.leftMargin=dp(8);item.addView(label,lp);
        item.setContentDescription(text);item.setSelected(false);
        item.setOnClickListener(v->action.run());return item;
    }

    private LinearLayout brandHeader() {
        LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);
        TextView name=label("Seguridad",20,palette.text,true);header.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        return header;
    }

    private LinearLayout card() {
        LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);view.setPadding(dp(16),dp(16),dp(16),dp(14));
        view.setBackground(glass(dp(22), palette.surface, palette.border, false));return view;
    }

    private ScrollView contentScroll() {
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);scroll.addView(content);
        return scroll;
    }

    private View iconBadge(String icon) {
        FrameLayout badge=new FrameLayout(this);
        badge.setBackground(round(palette.accentSoft,dp(20),palette.accentSoft));
        IconView view=new IconView(this,icon,palette.accent);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(26),dp(26),Gravity.CENTER);badge.addView(view,p);
        badge.setContentDescription(icon.equals("lock")?"Bóveda bloqueada":"Seguridad del dispositivo");
        return badge;
    }

    private View iconTextAction(String icon,String text,Runnable action) {
        LinearLayout box=row();box.setGravity(Gravity.CENTER);box.setPadding(dp(14),0,dp(14),0);
        box.setBackground(round(palette.accent,dp(16),palette.accent));box.setClickable(true);box.setFocusable(true);
        IconView glyph=new IconView(this,icon,palette.onAccent);box.addView(glyph,new LinearLayout.LayoutParams(dp(18),dp(18)));
        TextView title=label(text,14,palette.onAccent,true);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.leftMargin=dp(8);box.addView(title,p);
        box.setContentDescription(text);box.setOnClickListener(v->action.run());return box;
    }

    private View iconButton(String icon,String description) {
        FrameLayout frame=new FrameLayout(this);frame.setMinimumWidth(dp(48));frame.setMinimumHeight(dp(48));frame.setBackground(round(palette.raised,dp(14),palette.border));frame.setContentDescription(description);frame.setClickable(true);frame.setFocusable(true);
        frame.addView(new IconView(this,icon,palette.muted),new FrameLayout.LayoutParams(dp(20),dp(20),Gravity.CENTER));
        return frame;
    }

    private ActionControl wideAction(String icon,String text,Runnable action) {
        ActionControl box=new ActionControl(this);box.setGravity(Gravity.CENTER_VERTICAL);box.setPadding(dp(14),0,dp(14),0);box.setBackground(round(palette.surface,dp(15),palette.border));
        IconView glyph=new IconView(this,icon,palette.accent);box.addView(glyph,new LinearLayout.LayoutParams(dp(20),dp(20)));
        TextView title=label(text,14,palette.text,true);box.actionLabel=title;LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.leftMargin=dp(10);box.addView(title,p);
        if(action!=null){box.setClickable(true);box.setFocusable(true);box.setOnClickListener(v->action.run());}
        box.setContentDescription(text);return box;
    }

    private View initialBadge(String text) {
        FrameLayout frame=new FrameLayout(this);frame.setBackground(round(palette.accentSoft,dp(14),palette.accentSoft));
        String initial=text==null||text.trim().isEmpty()?"•":text.trim().substring(0,1).toUpperCase(Locale.ROOT);
        TextView label=label(initial,16,palette.accent,true);label.setGravity(Gravity.CENTER);frame.addView(label,new FrameLayout.LayoutParams(-1,-1));
        return frame;
    }

    private void searchBar() {
        LinearLayout box=row();box.setGravity(Gravity.CENTER_VERTICAL);box.setPadding(dp(14),0,dp(14),0);box.setBackground(round(palette.surface,dp(18),palette.border));
        box.addView(new IconView(this,"search",palette.muted),new LinearLayout.LayoutParams(dp(20),dp(20)));
        search=new EditText(this);search.setSingleLine(true);search.setHint("Buscar en tus claves");search.setHintTextColor(palette.muted);search.setTextColor(palette.text);search.setTextSize(15);
        search.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);search.setImeOptions(search.getImeOptions()|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);search.setBackgroundColor(Color.TRANSPARENT);search.setSaveEnabled(false);search.setPadding(dp(12),dp(12),0,dp(12));search.setText(query);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);box.addView(search,p);
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int before,int count){query=s.toString();populate();}public void afterTextChanged(android.text.Editable e){}});
        content.addView(box,new LinearLayout.LayoutParams(-1,dp(54)));
    }

    private void addEmptyState(boolean empty) {
        LinearLayout state=card();state.setGravity(Gravity.CENTER_HORIZONTAL);state.setPadding(dp(20),dp(30),dp(20),dp(30));
        View icon=iconBadge(empty?"key":"search");state.addView(icon,new LinearLayout.LayoutParams(dp(54),dp(54)));
        addSpace(state,dp(16));addText(state,empty?"Tu bóveda está vacía":"Sin resultados",18,palette.text,true,Gravity.CENTER);
        addText(state,empty?"Añade una clave para tenerla a mano.":"Prueba con otro nombre o usuario.",14,palette.muted,false,Gravity.CENTER);
        if(empty){addSpace(state,dp(12));View add=wideAction("add","Añadir primera clave",()->editEntry(null));state.addView(add,new LinearLayout.LayoutParams(-1,dp(48)));}
        list.addView(state,new LinearLayout.LayoutParams(-1,-2));
    }

    private void showLocked() {
        ScreenshotPolicy.apply(this, false);
        screen = SCREEN_LOCKED;
        selectedTab=TAB_VAULT;
        tabHost=null;vaultTabView=null;settingsTabView=null;navVaultItem=null;navSettingsItem=null;
        base();
        root.addView(contentScroll(),new LinearLayout.LayoutParams(-1,0,1));
        content.addView(brandHeader());
        addSpace(content, dp(42));
        content.addView(iconBadge("lock"),new LinearLayout.LayoutParams(dp(62),dp(62)));
        addSpace(content, dp(24));
        DeviceAuth.Method preferred=deviceAuth.preferredMethod();
        boolean biometrics=deviceAuth.biometricAvailable();
        boolean needsChange=preferred==DeviceAuth.Method.BIOMETRIC&&!biometrics;
        addText(content, preferred==null?"Elige cómo desbloquear":needsChange?"La biometría no está disponible":"Bóveda protegida", 28, palette.text, true, Gravity.START);
        addText(content, needsChange?"Elige otro método para volver a entrar.":preferred==null?"Tu elección se recordará para los próximos accesos.":"Confirma tu identidad para ver tus claves.", 15, palette.muted, false, Gravity.START);
        addSpace(content, dp(28));
        if(needsChange){
            button(content,"Cambiar método",palette.accent,this::showMethodChooser);
            addSpace(content,dp(10));
            secondaryButton(content,"Usar PIN o patrón",()->beginAuthentication(DeviceAuth.Method.CREDENTIAL));
        } else if(preferred==null){
            if(biometrics){button(content,"Elegir biometría",palette.accent,()->beginAuthentication(DeviceAuth.Method.BIOMETRIC));addSpace(content,dp(10));}
            secondaryButton(content,"Elegir PIN o patrón",()->beginAuthentication(DeviceAuth.Method.CREDENTIAL));
        } else {
            DeviceAuth.Method alternate=preferred==DeviceAuth.Method.BIOMETRIC?DeviceAuth.Method.CREDENTIAL:DeviceAuth.Method.BIOMETRIC;
            if(preferred==DeviceAuth.Method.CREDENTIAL||biometrics){
                button(content,preferred==DeviceAuth.Method.CREDENTIAL?"Desbloquear con PIN":"Desbloquear con biometría",palette.accent,()->beginAuthentication(preferred));
            }
            if(alternate==DeviceAuth.Method.CREDENTIAL||biometrics){
                addSpace(content,dp(10));
                secondaryButton(content,alternate==DeviceAuth.Method.CREDENTIAL?"Usar PIN o patrón":"Usar biometría",()->beginAuthentication(alternate));
            } else {
                addSpace(content,dp(10));secondaryButton(content,"Cambiar método",this::showMethodChooser);
            }
        }
    }

    private void showMethodChooser() {
        java.util.ArrayList<DeviceAuth.Method> methods=new java.util.ArrayList<>();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        if(deviceAuth.biometricAvailable()){methods.add(DeviceAuth.Method.BIOMETRIC);labels.add("Biometría");}
        methods.add(DeviceAuth.Method.CREDENTIAL);labels.add("PIN, patrón o contraseña");
        new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Elegir método de acceso")
                .setItems(labels.toArray(new String[0]),(dialog,which)->beginAuthentication(methods.get(which)))
                .setNegativeButton("Cancelar",null).show();
    }

    private void maybeAutoPrompt() {
        if(authInProgress||unlocked||screen!=SCREEN_LOCKED||promptAttemptedThisForeground||pendingInstallAfterSettings)return;
        DeviceAuth.Method preferred=deviceAuth.preferredMethod();
        if(preferred==null)return;
        if(preferred==DeviceAuth.Method.BIOMETRIC&&!deviceAuth.biometricAvailable())return;
        promptAttemptedThisForeground=true;
        beginAuthentication(preferred);
    }

    private void beginAuthentication(DeviceAuth.Method method) {
        if(authInProgress)return;
        if(!DeviceAuth.hasSecureLock(this)){showNoLock();return;}
        promptAttemptedThisForeground=true;
        authInProgress=true;
        deviceAuth.authenticate(method,ok->{
            authInProgress=false;
            if(ok){
                deviceAuth.remember(method);
                unlocked=true;lockOnResume=false;selectedTab=TAB_VAULT;
                showVault();
                if(updateFragment!=null&&!installerLaunched)updateFragment.dispatchPending();
                resumePendingBackup();
            } else {
                clearPendingBackup();
                unlocked=false;showLocked();
            }
        });
    }

    private void showVault() {
        if (!unlocked) { showLocked(); return; }
        screen = SCREEN_TABS;
        applyScreenshotPolicy();
        query="";
        base();
        tabHost = new HorizontalSwipeHost(this);
        vaultTabView = buildVaultTab();
        settingsTabView = buildSettingsPage();
        tabHost.setPages(vaultTabView, settingsTabView, selectedTab, tab -> {
            selectedTab = tab;
            updateNavItem(navVaultItem, selectedTab == TAB_VAULT);
            updateNavItem(navSettingsItem, selectedTab == TAB_SETTINGS);
        });
        root.addView(tabHost, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(navBar());
        updateNavItem(navVaultItem, selectedTab == TAB_VAULT);
        updateNavItem(navSettingsItem, selectedTab == TAB_SETTINGS);
    }

    private View buildVaultTab() {
        ScrollView scroll=contentScroll();
        LinearLayout top=brandHeader();
        View add=iconTextAction("add","Nueva clave",()->editEntry(null));
        top.addView(add,new LinearLayout.LayoutParams(-2,dp(46)));
        content.addView(top);
        addSpace(content,dp(28));
        LinearLayout heading=row();heading.setGravity(Gravity.BOTTOM);
        TextView title=label("Tus claves",28,palette.text,true);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        content.addView(heading);
        entryCount=label("",14,palette.muted,false);entryCount.setPadding(0,dp(4),0,dp(5));content.addView(entryCount);
        addSpace(content,dp(14));
        searchBar();
        addSpace(content,dp(12));
        LinearLayout tools = row();
        tools.setGravity(Gravity.CENTER_VERTICAL);
        View generate = wideAction("key", "Generar", this::generatePassword);
        tools.addView(generate, new LinearLayout.LayoutParams(0, dp(50), 1));
        View review = wideAction("shield", "Revisión", this::reviewPasswords);
        LinearLayout.LayoutParams reviewParams = new LinearLayout.LayoutParams(0, dp(50), 1);
        reviewParams.leftMargin = dp(8);
        tools.addView(review, reviewParams);
        content.addView(tools, new LinearLayout.LayoutParams(-1, -2));
        addSpace(content, dp(14));
        HorizontalScrollView filters = new HorizontalScrollView(this);
        filters.setHorizontalScrollBarEnabled(false);
        filters.setFillViewport(false);
        filterChips = row();
        filterChips.setGravity(Gravity.CENTER_VERTICAL);
        filters.addView(filterChips, new HorizontalScrollView.LayoutParams(-2, dp(42)));
        content.addView(filters, new LinearLayout.LayoutParams(-1, dp(44)));
        addSpace(content,dp(10));
        list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);content.addView(list);
        populate();
        return scroll;
    }

    private View buildSettingsPage() {
        return new SettingsPanel(this,palette,new SettingsPanel.Listener(){
            @Override public void onThemeChanged(){
                palette=ThemePalette.load(MainActivity.this);
                palette.applyTheme(MainActivity.this);palette.applyWindow(MainActivity.this);
                if(!unlocked||screen!=SCREEN_TABS||isFinishing())return;
                int keep=selectedTab;showVault();selectTab(keep,false);
            }
            @Override public void onEnableAutofill(){enableAutofill();}
            @Override public void onCheckUpdates(){checkForUpdates();}
            @Override public void onCreateBackupRequested(){launchBackupPicker(true);}
            @Override public void onRestoreBackupRequested(){launchBackupPicker(false);}
            @Override public void onScreenshotPreferenceRequested(boolean allow){requestScreenshotPreference(allow);}
        }).create();
    }

    private void applyScreenshotPolicy() {
        ScreenshotPolicy.apply(this, unlocked && screen == SCREEN_TABS);
    }

    private void refreshSettingsTab() {
        if (!unlocked || screen != SCREEN_TABS || tabHost == null) return;
        settingsTabView = buildSettingsPage();
        tabHost.replacePage(TAB_SETTINGS, settingsTabView);
        selectTab(TAB_SETTINGS, false);
    }

    private void requestScreenshotPreference(boolean allow) {
        if (!unlocked || screen != SCREEN_TABS) return;
        if (!allow) {
            ScreenshotPolicy.setAllowed(this, false);
            applyScreenshotPolicy();
            refreshSettingsTab();
            return;
        }
        AlertDialog warning = new AlertDialog.Builder(palette.dialogContext(this))
                .setTitle("Permitir capturas de pantalla")
                .setMessage("Android podrá guardar todo lo que esté visible en Seguridad, incluidos nombres, usuarios y cualquier contraseña que hayas revelado. Las capturas se vuelven a bloquear cuando la bóveda se bloquea o sales de la aplicación; los diálogos de contraseña siguen protegidos.")
                .setNegativeButton("Cancelar", (dialog, which) -> refreshSettingsTab())
                .setPositiveButton("Permitir capturas", (dialog, which) -> {
                    if (!unlocked || screen != SCREEN_TABS) return;
                    ScreenshotPolicy.setAllowed(this, true);
                    applyScreenshotPolicy();
                    refreshSettingsTab();
                }).create();
        warning.setOnShowListener(dialog -> {
            if (warning.getWindow() != null)
                warning.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        });
        warning.setOnCancelListener(dialog -> refreshSettingsTab());
        activeDialogs.add(warning);
        warning.setOnDismissListener(dialog -> activeDialogs.remove(warning));
        warning.show();
    }

    private void selectTab(int tab, boolean animate) {
        if (!unlocked || screen != SCREEN_TABS || tabHost == null) return;
        tabHost.selectTab(tab, animate);
    }

    private void updateNavItem(View item,boolean selected) {
        if(item==null)return;
        item.setSelected(selected);
        item.setContentDescription((item==navSettingsItem?"Ajustes":"Bóveda")+(selected?", seleccionada":""));
        item.setBackground(round(selected?palette.accentSoft:Color.TRANSPARENT,dp(24),selected?palette.accentSoft:Color.TRANSPARENT));
        if(item instanceof LinearLayout && ((LinearLayout)item).getChildCount()>1){
            LinearLayout row=(LinearLayout)item;
            ((IconView)row.getChildAt(0)).setTint(selected?palette.accent:palette.muted);
            TextView text=(TextView)row.getChildAt(1);text.setTextColor(selected?palette.accent:palette.muted);text.setTypeface(Typeface.DEFAULT,selected?Typeface.BOLD:Typeface.NORMAL);
        }
    }

    private void populate() {
        if (list == null || vault == null) return;
        list.removeAllViews();
        List<Vault.Entry> entries;
        try {
            entries = vault.list();
            if (entryCount != null) entryCount.setText(entries.size() +
                    (entries.size() == 1 ? " elemento guardado" : " elementos guardados"));
        } catch (Exception e) {
            addText(list, "No se pudieron cargar las claves.", 15, palette.muted, false, Gravity.CENTER);
            return;
        }
        rebuildFilters(entries);
        ArrayList<Vault.Entry> orderedEntries = new ArrayList<>(entries);
        orderedEntries.sort((first, second) -> Boolean.compare(second.favorite, first.favorite));
        int shown = 0;
        String q = query.toLowerCase(Locale.ROOT).trim();
        for (Vault.Entry entry : orderedEntries) {
            if (favoritesOnly && !entry.favorite) continue;
            if (!selectedCategory.isEmpty() && !selectedCategory.equals(entry.category)) continue;
            BrandCatalog.Item service = entry.icon == null || entry.icon.isEmpty()
                    ? null : BrandCatalog.byId(entry.icon);
            if (service == null) service = BrandCatalog.matchOrigin(this, entry.origin);
            String serviceName = service == null ? "" : service.name.toLowerCase(Locale.ROOT);
            if (!q.isEmpty() && !(entry.label.toLowerCase(Locale.ROOT).contains(q)
                    || entry.username.toLowerCase(Locale.ROOT).contains(q)
                    || safeHost(entry.origin).toLowerCase(Locale.ROOT).contains(q)
                    || serviceName.contains(q))) continue;
            shown++;
            LinearLayout item = card();
            item.setPadding(dp(14), dp(14), dp(14), dp(12));
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(entry.label + ", " + (entry.username.isEmpty() ? "sin usuario" : entry.username));
            item.setOnClickListener(v -> showEntryDetail(entry));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
            cp.bottomMargin = dp(10);
            list.addView(item, cp);
            LinearLayout head = row();
            head.setGravity(Gravity.CENTER_VERTICAL);
            String iconName = entry.icon == null || entry.icon.isEmpty() ? "globe" : entry.icon;
            FrameLayout mark = new FrameLayout(this);
            mark.setBackground(round(palette.accentSoft, dp(16), palette.accentSoft));
            ImageView brandIcon = new ImageView(this);
            brandIcon.setImageDrawable(BrandCatalog.iconFor(this, entry.origin, iconName, palette.accent));
            brandIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            mark.addView(brandIcon, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
            head.addView(mark, new LinearLayout.LayoutParams(dp(48), dp(48)));
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            addText(info, entry.label, 16, palette.text, true, Gravity.START);
            String secondary = entry.username.isEmpty() ? safeHost(entry.origin) : entry.username;
            addText(info, secondary.isEmpty() ? "Sin usuario" : secondary, 13, palette.muted, false, Gravity.START);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, -2, 1);
            ip.leftMargin = dp(11);
            head.addView(info, ip);
            View favorite = iconButton(entry.favorite ? "star_filled" : "star", entry.favorite ? "Quitar de favoritos" : "Añadir a favoritos");
            favorite.setOnClickListener(v -> toggleFavorite(entry));
            head.addView(favorite);
            View more = iconButton("more", "Más opciones para " + entry.label);
            more.setOnClickListener(v -> entryMenu(entry));
            head.addView(more);
            item.addView(head);
            LinearLayout tags = row();
            tags.setGravity(Gravity.CENTER_VERTICAL);
            if (entry.category != null && !entry.category.isEmpty()) addPill(tags, displayCategory(entry.category));
            String host = safeHost(entry.origin);
            if (!host.isEmpty()) addPill(tags, host);
            if (tags.getChildCount() > 0) {
                LinearLayout.LayoutParams tagsParams = new LinearLayout.LayoutParams(-1, -2);
                tagsParams.topMargin = dp(8);
                item.addView(tags, tagsParams);
            }
            LinearLayout footer = row();
            footer.setGravity(Gravity.CENTER_VERTICAL);
            TextView changed = label(changedText(entry.passwordChangedAt), 12, palette.muted, false);
            footer.addView(changed, new LinearLayout.LayoutParams(0, -2, 1));
            TextView open = label("Ver detalles  ›", 13, palette.accent, true);
            footer.addView(open);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
            fp.topMargin = dp(10);
            item.addView(footer, fp);
        }
        if (shown == 0) addEmptyState(entries.isEmpty());
    }

    private void rebuildFilters(List<Vault.Entry> entries) {
        if (filterChips == null) return;
        filterChips.removeAllViews();
        addFilterChip("Todos", "", false);
        addFilterChip("Favoritos", "@favorites", true);
        LinkedHashSet<String> categories = new LinkedHashSet<>();
        for (Vault.Entry e : entries) if (e.category != null && !e.category.trim().isEmpty()) categories.add(e.category);
        if (!selectedCategory.isEmpty() && !selectedCategory.equals("@favorites") && !categories.contains(selectedCategory)) selectedCategory = "";
        for (String category : categories) addFilterChip(displayCategory(category), category, false);
    }

    private void addFilterChip(String title, String value, boolean favoriteFilter) {
        boolean selected = favoriteFilter ? favoritesOnly : (!favoriteFilter && !value.equals("@favorites") && selectedCategory.equals(value));
        if (value.isEmpty()) selected = !favoritesOnly && selectedCategory.isEmpty();
        TextView chip = label(title, 13, selected ? palette.accent : palette.muted, selected);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(14), 0, dp(14), 0);
        chip.setMinHeight(dp(36));
        chip.setBackground(round(selected ? palette.accentSoft : palette.surface, dp(18), selected ? palette.accentSoft : palette.border));
        chip.setSelected(selected);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setContentDescription(title + (selected ? ", seleccionado" : ", filtro"));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(36));
        p.rightMargin = dp(8);
        filterChips.addView(chip, p);
        chip.setOnClickListener(v -> {
            favoritesOnly = value.equals("@favorites");
            selectedCategory = value.startsWith("@") || value.isEmpty() ? "" : value;
            populate();
        });
    }

    private void addPill(LinearLayout row, String text) {
        TextView pill = label(text, 11, palette.muted, false);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(9), dp(3), dp(9), dp(3));
        pill.setBackground(round(palette.raised, dp(12), palette.border));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = dp(6);
        row.addView(pill, p);
    }

    private void toggleFavorite(Vault.Entry e) {
        if (!unlocked) return;
        try {
            Vault.Entry updated = vault.toggleFavorite(e.id);
            if (updated == null) Toast.makeText(this, "La clave ya no está disponible.", Toast.LENGTH_SHORT).show();
            populate();
        } catch (Exception ex) { Toast.makeText(this, "No se pudo actualizar el favorito.", Toast.LENGTH_SHORT).show(); }
    }

    private String safeHost(String origin) {
        if (origin == null || origin.isEmpty()) return "";
        try {
            Uri uri = Uri.parse(origin);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) return "";
            return uri.getHost();
        } catch (Exception ignored) { return ""; }
    }

    private String changedText(long timestamp) {
        if (timestamp <= 0) return "Fecha de cambio no disponible";
        return "Actualizada " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(timestamp));
    }

    private void entryMenu(Vault.Entry e) {
        if (!unlocked) return;
        String[] options={"Ver detalles","Editar","Eliminar"};
        AlertDialog menu=new AlertDialog.Builder(palette.dialogContext(this)).setTitle(e.label).setItems(options,(d,w)->{
            if (!unlocked) return;
            if (w == 0) showEntryDetail(e);
            else if (w == 1) editEntry(e);
            else {
                AlertDialog confirm=new AlertDialog.Builder(palette.dialogContext(this)).setTitle("¿Eliminar esta clave?")
                    .setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(x,y)->{
                        if (!unlocked) return;
                        try{vault.delete(e.id);populate();}catch(Exception ex){Toast.makeText(this,"No se pudo eliminar la clave",Toast.LENGTH_SHORT).show();}
                    }).create();
                trackDialog(confirm);confirm.show();
            }
        }).create();
        trackDialog(menu);menu.show();
    }

    private void showEntryDetail(Vault.Entry entry) {
        if (!unlocked) return;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(8), dp(22), dp(8));
        addText(panel, entry.label, 21, palette.text, true, Gravity.START);
        String host = safeHost(entry.origin);
        if (!host.isEmpty()) addText(panel, host, 14, palette.muted, false, Gravity.START);
        addSpace(panel, dp(8));
        addText(panel, "Usuario", 12, palette.muted, true, Gravity.START);
        addText(panel, entry.username.isEmpty() ? "Sin usuario" : entry.username, 16, palette.text, false, Gravity.START);
        addSpace(panel, dp(8));
        addText(panel, "Contraseña", 12, palette.muted, true, Gravity.START);
        TextView secret = label("••••••••••••", 16, palette.text, true);
        secret.setTextIsSelectable(false);
        secret.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        panel.addView(secret);
        addSpace(panel, dp(8));
        addText(panel, changedText(entry.passwordChangedAt), 12, palette.muted, false, Gravity.START);
        if (entry.category != null && !entry.category.isEmpty()) addText(panel, "Categoría · " + displayCategory(entry.category), 13, palette.muted, false, Gravity.START);
        addText(panel, entry.favorite ? "En Favoritos" : "No está en Favoritos", 13, palette.muted, false, Gravity.START);
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Detalles de la clave").setView(panel)
                .setNegativeButton("Cerrar", null).setNeutralButton("Copiar", null).setPositiveButton("Editar", null).create();
        dialog.setOnShowListener(v -> {
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            panel.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            secret.setOnClickListener(view -> {
                boolean visible = secret.getTag() != null && Boolean.TRUE.equals(secret.getTag());
                secret.setTag(!visible);
                secret.setText(visible ? "••••••••••••" : entry.password);
                secret.setContentDescription(visible ? "Contraseña oculta" : "Contraseña visible");
            });
            secret.setClickable(true);
            secret.setFocusable(true);
            secret.setContentDescription("Contraseña oculta. Toca para mostrar.");
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> copySensitive(entry.password));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> { dialog.dismiss(); editEntry(entry); });
        });
        secretDialogs.add(dialog);
        trackDialog(dialog);
        dialog.setOnDismissListener(d -> { secret.setText("••••••••••••"); secret.setTag(false); secretDialogs.remove(dialog); activeDialogs.remove(dialog); });
        dialog.show();
    }

    private void copySensitive(String value) {
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("Contraseña", value);
            if (Build.VERSION.SDK_INT >= 33) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                clip.getDescription().setExtras(extras);
            }
            clipboard.setPrimaryClip(clip);
            Toast.makeText(this, "Contraseña copiada.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Toast.makeText(this, "No se pudo copiar la contraseña.", Toast.LENGTH_SHORT).show(); }
    }

    private void reviewPasswords() {
        if (!unlocked) return;
        List<Vault.Entry> entries;
        try { entries = vault.list(); }
        catch (Exception e) { Toast.makeText(this, "No se pudo revisar la bóveda.", Toast.LENGTH_SHORT).show(); return; }
        Map<String, List<String>> reuse = new HashMap<>();
        List<String> weak = new ArrayList<>();
        for (Vault.Entry e : entries) {
            reuse.computeIfAbsent(e.password, k -> new ArrayList<>()).add(e.label);
            List<String> reasons = weaknessReasons(e.password);
            if (!reasons.isEmpty()) weak.add("• " + e.label + ": " + String.join(", ", reasons));
        }
        List<String> repeated = new ArrayList<>();
        for (List<String> names : reuse.values()) if (names.size() > 1) repeated.add("• " + String.join(", ", names));
        StringBuilder report = new StringBuilder();
        report.append("Contraseñas reutilizadas: ").append(repeated.size());
        if (!repeated.isEmpty()) { report.append("\n").append(String.join("\n", repeated)); }
        report.append("\n\nClaves que conviene reforzar: ").append(weak.size());
        if (!weak.isEmpty()) report.append("\n").append(String.join("\n", weak));
        if (entries.isEmpty()) report.append("\n\nAñade claves para iniciar una revisión.");
        ScrollView scroll = new ScrollView(this);
        TextView body = label(report.toString(), 14, palette.text, false);
        body.setPadding(dp(22), dp(6), dp(22), dp(14));
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Revisión local de contraseñas")
                .setMessage("El análisis se ejecuta en este dispositivo y no envía datos.")
                .setView(scroll).setPositiveButton("Cerrar", null).create();
        trackDialog(dialog);
        dialog.setOnShowListener(v -> { if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); });
        dialog.show();
    }

    private List<String> weaknessReasons(String password) {
        List<String> reasons = new ArrayList<>();
        if (password.length() < 12) reasons.add("menos de 12 caracteres");
        boolean lower = false, upper = false, digit = false, symbol = false, same = true;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            lower |= Character.isLowerCase(c); upper |= Character.isUpperCase(c);
            digit |= Character.isDigit(c); symbol |= !Character.isLetterOrDigit(c);
            if (i > 0 && c != password.charAt(i - 1)) same = false;
        }
        int classes = (lower ? 1 : 0) + (upper ? 1 : 0) + (digit ? 1 : 0) + (symbol ? 1 : 0);
        if (classes < 3) reasons.add("poca variedad de caracteres");
        String normalized = password.toLowerCase(Locale.ROOT);
        for (String pattern : new String[]{"password", "qwerty", "1234", "admin", "welcome"}) {
            if (normalized.contains(pattern)) { reasons.add("incluye una secuencia común"); break; }
        }
        if (same && password.length() > 0) reasons.add("repite el mismo carácter");
        return reasons;
    }

    private void editEntry(Vault.Entry original) { editEntry(original, null); }

    private void editEntry(Vault.Entry original, String generatedPassword) {
        if (!unlocked) return;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(8), dp(22), 0);
        EditText title = field("Nombre (por ejemplo, Correo)", original == null ? "" : original.label, false);
        EditText user = field("Usuario o correo", original == null ? "" : original.username, false);
        EditText pass = field("Contraseña", generatedPassword != null ? generatedPassword : original == null ? "" : original.password, true);
        TextView categoryLabel = label("Categoría", 13, palette.muted, true);
        categoryLabel.setPadding(0, dp(4), 0, dp(2));
        Spinner category = new Spinner(this);
        String[] categories = {"Sin categoría", "Correo", "Redes sociales", "Cuenta", "Trabajo", "Compras", "Personal"};
        String[] categoryKeys = {"", "email", "social", "account", "work", "shopping", "personal"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, categories);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        category.setAdapter(adapter);
        String initialCategory = original == null ? "" : original.category;
        int selectedCategoryIndex = 0;
        for (int i = 0; i < categoryKeys.length; i++) if (categoryKeys[i].equalsIgnoreCase(initialCategory)) selectedCategoryIndex = i;
        category.setSelection(selectedCategoryIndex);
        CheckBox favorite = new CheckBox(this);
        favorite.setText("Guardar en Favoritos");
        favorite.setTextColor(palette.text);
        favorite.setChecked(original != null && original.favorite);
        View chooseBrand = wideAction("globe", "Elegir servicio", null);
        chooseBrand.setOnClickListener(v -> openBrandCatalog(title, category, original));
        form.addView(title);
        form.addView(user);
        form.addView(pass);
        form.addView(chooseBrand, new LinearLayout.LayoutParams(-1, dp(48)));
        form.addView(categoryLabel);
        form.addView(category, new LinearLayout.LayoutParams(-1, dp(48)));
        if (original == null) form.addView(favorite);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(this)).setTitle(original == null ? "Nueva clave" : "Editar clave").setView(scroll)
                .setNegativeButton("Cancelar", null).setPositiveButton("Guardar", null).create();
        dialog.setOnShowListener(x -> {
            if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            form.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            sensitiveFields.add(pass);
            secretDialogs.add(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (title.getText().toString().trim().isEmpty() || pass.getText().length() == 0) { title.setError("Indica un nombre"); return; }
                if (!unlocked) return;
                String cat = categoryKeys[category.getSelectedItemPosition()];
                String icon = original == null ? "" : original.icon;
                if (pendingIcon != null) { icon = pendingIcon; pendingIcon = null; }
                String origin = original == null ? "" : original.origin;
                Vault.Entry entry = new Vault.Entry(original == null ? null : original.id,
                        title.getText().toString().trim(), origin, user.getText().toString(), pass.getText().toString(),
                        icon, cat, original == null ? favorite.isChecked() : original.favorite,
                        original == null ? 0L : original.passwordChangedAt);
                try {
                    if (original == null) vault.save(entry);
                    else vault.saveEdited(entry, original.password);
                    dialog.dismiss(); populate();
                } catch (IllegalStateException stale) {
                    Toast.makeText(this, "La clave cambió mientras la editabas. Ábrela de nuevo.", Toast.LENGTH_LONG).show();
                } catch (Exception e) { Toast.makeText(this, "No se pudo guardar la clave", Toast.LENGTH_SHORT).show(); }
            });
        });
        dialog.setOnDismissListener(d -> { pass.setText(""); sensitiveFields.remove(pass); secretDialogs.remove(dialog); activeDialogs.remove(dialog); pendingIcon = null; });
        activeDialogs.add(dialog);
        dialog.show();
    }

    private String pendingIcon;

    private void openBrandCatalog(EditText title, Spinner category, Vault.Entry original) {
        if (!unlocked) return;
        AlertDialog picker = CatalogPicker.show(this, item -> {
            if (!unlocked || isFinishing()) return;
            if (title.getText().toString().trim().isEmpty()) title.setText(item.name);
            pendingIcon = item.iconKey;
            for (int i = 0; i < category.getCount(); i++) {
                if (categoriesMatch(category.getItemAtPosition(i).toString(), item.category)) { category.setSelection(i); break; }
            }
        });
        trackDialog(picker);
    }

    private boolean categoriesMatch(String editorCategory, String catalogCategory) {
        if (catalogCategory == null) return false;
        String normalized = catalogCategory.toLowerCase(Locale.ROOT);
        return (normalized.equals("social") && editorCategory.equals("Redes sociales"))
                || (normalized.equals("email") && editorCategory.equals("Correo"))
                || (normalized.equals("account") && editorCategory.equals("Cuenta"))
                || (normalized.equals("work") && editorCategory.equals("Trabajo"))
                || (normalized.equals("shopping") && editorCategory.equals("Compras"))
                || (normalized.equals("personal") && editorCategory.equals("Personal"));
    }

    private String displayCategory(String category) {
        if (category == null) return "";
        switch (category.toLowerCase(Locale.ROOT)) {
            case "email": return "Correo";
            case "social": return "Redes sociales";
            case "account": return "Cuenta";
            case "work": return "Trabajo";
            case "shopping": return "Compras";
            case "personal": return "Personal";
            default: return category;
        }
    }

    private void generatePassword() {
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(22),dp(8),dp(22),0);
        SeekBar size=new SeekBar(this);size.setMax(48);size.setProgress(16);TextView value=label("Longitud: 24",14,palette.muted,false);
        EditText generated=field("Contraseña generada",PasswordGenerator.generate(24),true);box.addView(value);box.addView(size);box.addView(generated);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean u){int length=p+8;value.setText("Longitud: "+length);generated.setText(PasswordGenerator.generate(length));}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        AlertDialog generator=new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Generador seguro").setView(box).setNegativeButton("Cerrar",null).setPositiveButton("Usar en una clave",(d,w)->editEntry(null, generated.getText().toString())).setNeutralButton("Regenerar",null).create();
        generator.setOnShowListener(v->{generator.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);sensitiveFields.add(generated);secretDialogs.add(generator);generator.getButton(-3).setOnClickListener(w->generated.setText(PasswordGenerator.generate(size.getProgress()+8)));});
        generator.setOnDismissListener(d->{generated.setText("");sensitiveFields.remove(generated);secretDialogs.remove(generator);activeDialogs.remove(generator);});
        activeDialogs.add(generator);
        generator.show();
    }

    private void launchBackupPicker(boolean export) {
        if (!unlocked || screen != SCREEN_TABS) return;
        try {
            Intent intent;
            if (export) {
                intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/octet-stream");
                intent.putExtra(Intent.EXTRA_TITLE, "seguridad-backup.sgv");
                startActivityForResult(intent, BACKUP_EXPORT_REQUEST);
            } else {
                intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                startActivityForResult(intent, BACKUP_IMPORT_REQUEST);
            }
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No hay una aplicación de archivos disponible.", Toast.LENGTH_LONG).show();
        }
    }

    private void clearPendingBackup() {
        pendingBackupUri = null;
        pendingBackupOperation = 0;
    }

    private void resumePendingBackup() {
        if (!unlocked || isFinishing() || pendingBackupUri == null || pendingBackupOperation == 0) return;
        if (screen == SCREEN_TABS) selectTab(TAB_SETTINGS, false);
        Uri uri = pendingBackupUri;
        int operation = pendingBackupOperation;
        clearPendingBackup();
        showBackupPassphrase(uri, operation);
    }

    private void showBackupPassphrase(Uri uri, int operation) {
        boolean exporting = operation == BACKUP_EXPORT_REQUEST;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(6), dp(22), dp(4));
        addText(form, (exporting ? "Crea una contraseña para cifrar la copia." : "Introduce la contraseña usada al crear la copia.")
                + " Usa entre " + BackupCodec.MIN_PASSPHRASE_LENGTH + " y " + BackupCodec.MAX_PASSPHRASE_LENGTH + " caracteres.", 14, palette.muted, false, Gravity.START);
        EditText passphrase = field("Contraseña de la copia", "", true);
        EditText confirmation = field("Repite la contraseña", "", true);
        form.addView(passphrase);
        if (exporting) form.addView(confirmation);
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(this))
                .setTitle(exporting ? "Crear copia cifrada" : "Restaurar copia")
                .setView(form).setNegativeButton("Cancelar", null).setPositiveButton(exporting ? "Cifrar copia" : "Abrir copia", null).create();
        dialog.setOnShowListener(v -> {
            if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            form.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            sensitiveFields.add(passphrase);
            if (exporting) sensitiveFields.add(confirmation);
            secretDialogs.add(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                int secretLength = passphrase.length();
                if (secretLength < BackupCodec.MIN_PASSPHRASE_LENGTH || secretLength > BackupCodec.MAX_PASSPHRASE_LENGTH) {
                    passphrase.setError("Usa entre " + BackupCodec.MIN_PASSPHRASE_LENGTH + " y " + BackupCodec.MAX_PASSPHRASE_LENGTH + " caracteres"); return;
                }
                if (exporting && !sameText(passphrase, confirmation)) { confirmation.setError("Las contraseñas no coinciden"); return; }
                if (!unlocked) return;
                char[] secret = new char[secretLength];
                passphrase.getText().getChars(0, secretLength, secret, 0);
                passphrase.setText(""); confirmation.setText("");
                dialog.dismiss();
                BackupController controller = new BackupController(this, vault);
                if (exporting) {
                    controller.export(uri, secret, new BackupController.Callback<Void>() {
                        @Override public void onSuccess(Void result) { if (unlocked) Toast.makeText(MainActivity.this, "Copia cifrada creada.", Toast.LENGTH_LONG).show(); }
                        @Override public void onError(String error) { if (unlocked) showBackupError(error == null ? "No se pudo crear la copia." : error); }
                    });
                } else {
                    controller.readImport(uri, secret, new BackupController.Callback<BackupController.ImportPreview>() {
                        @Override public void onSuccess(BackupController.ImportPreview preview) { if (unlocked) showRestorePreview(controller, preview); else controller.discardImport(preview); }
                        @Override public void onError(String error) { if (unlocked) showBackupError(error == null ? "No se pudo abrir la copia." : error); }
                    });
                }
            });
        });
        dialog.setOnDismissListener(d -> {
            passphrase.setText(""); confirmation.setText("");
            sensitiveFields.remove(passphrase); sensitiveFields.remove(confirmation); secretDialogs.remove(dialog); activeDialogs.remove(dialog);
        });
        activeDialogs.add(dialog);
        dialog.show();
    }

    private boolean sameText(EditText first, EditText second) {
        if (first.length() != second.length()) return false;
        for (int i = 0; i < first.length(); i++) {
            if (first.getText().charAt(i) != second.getText().charAt(i)) return false;
        }
        return true;
    }

    private void showRestorePreview(BackupController controller, BackupController.ImportPreview preview) {
        if (!unlocked || screen != SCREEN_TABS) { controller.discardImport(preview); return; }
        String detail = "Nuevas claves: " + preview.additions + "\nYa existentes: " + preview.duplicates + "\nConflictos: " + preview.conflicts
                + "\n\nLas claves importadas se combinarán con la bóveda actual.";
        final boolean[] confirmed = {false};
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Revisar restauración")
                .setMessage(detail).setNegativeButton("Cancelar", null)
                .setPositiveButton("Combinar claves", (d, w) -> {
                    if (!unlocked) return;
                    confirmed[0] = true;
                    controller.applyImport(preview, new BackupController.Callback<Vault.RestorePreview>() {
                        @Override public void onSuccess(Vault.RestorePreview result) {
                            if (unlocked) { populate(); showBackupResult(result); }
                        }
                        @Override public void onError(String error) { if (unlocked) showBackupError(error == null ? "No se pudo restaurar la copia." : error); }
                    });
                }).create();
        trackDialog(dialog);
        dialog.setOnDismissListener(d -> {
            activeDialogs.remove(dialog);
            if (!confirmed[0]) controller.discardImport(preview);
        });
        dialog.setOnShowListener(v -> { if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); });
        dialog.show();
    }

    private void showBackupResult(Vault.RestorePreview result) {
        new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Restauración completa")
                .setMessage("Añadidas: " + result.additions + "\nOmitidas: " + result.duplicates + "\nConflictos: " + result.conflicts)
                .setPositiveButton("Cerrar", null).show();
    }

    private void showBackupError(String message) {
        new AlertDialog.Builder(palette.dialogContext(this)).setMessage(message).setPositiveButton("Cerrar", null).show();
    }

    private void enableAutofill() {
        if(android.os.Build.VERSION.SDK_INT<26){Toast.makeText(this,"Autorrelleno requiere Android 8 o posterior.",Toast.LENGTH_SHORT).show();return;}
        try {Intent i=new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);i.setData(android.net.Uri.parse("package:"+getPackageName()));startActivity(i);}
        catch(Exception e){new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Activar autorrelleno").setMessage("Abre Ajustes > Contraseñas y autorrelleno y elige Seguridad como servicio. Android puede no ofrecer el acceso directo en este dispositivo.").setPositiveButton("Abrir ajustes",(d,w)->startActivity(new Intent(Settings.ACTION_SETTINGS))).setNegativeButton("Cerrar",null).show();}
    }

    private void checkForUpdates() {
        installerLaunched = false;
        if (updateFragment == null) updateFragment = (UpdateFragment) getFragmentManager().findFragmentByTag(UPDATE_FRAGMENT_TAG);
        if (updateFragment == null) { Toast.makeText(this,"No se pudo iniciar la búsqueda.",Toast.LENGTH_SHORT).show(); return; }
        updateFragment.checkForUpdates();
    }

    private void onUpdateState(int state, ReleaseUpdater.Release release, File apk, String error) {
        if (!activityResumed || isFinishing() || !unlocked || screen != SCREEN_TABS) return;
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
                AlertDialog available = new AlertDialog.Builder(palette.dialogContext(this))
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
                AlertDialog ready = new AlertDialog.Builder(palette.dialogContext(this))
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
        TextView text = label(message,15,palette.text,false); text.setPadding(dp(16),0,0,0); body.addView(text);
        updateProgress = new AlertDialog.Builder(palette.dialogContext(this)).setView(body).setCancelable(false).create();
        trackDialog(updateProgress); updateProgress.show();
    }

    private void showUpdateMessage(String message) {
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(this)).setMessage(message).setPositiveButton("Aceptar",null).create();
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
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(24),dp(20),dp(24),dp(16));
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        root.setBackgroundColor(palette.bg);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left, top, right, bottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                left=bars.left;top=bars.top;right=bars.right;bottom=bars.bottom;
            } else { left=insets.getSystemWindowInsetLeft();top=insets.getSystemWindowInsetTop();right=insets.getSystemWindowInsetRight();bottom=insets.getSystemWindowInsetBottom(); }
            view.setPadding(dp(24)+left,dp(20)+top,dp(24)+right,dp(16)+bottom);
            return insets;
        });
        setContentView(root);root.requestApplyInsets();list=null;content=null;entryCount=null;
    }
    private void trackDialog(AlertDialog dialog){
        activeDialogs.add(dialog);
        dialog.setOnDismissListener(d -> activeDialogs.remove(dialog));
    }
    private int dp(int value){ return (int)(value * getResources().getDisplayMetrics().density + 0.5f); }
    private EditText field(String hint,String text,boolean secret){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setHintTextColor(palette.muted);e.setTextColor(palette.text);e.setText(text);e.setTextSize(16);int safe=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;e.setInputType(secret?safe|InputType.TYPE_TEXT_VARIATION_PASSWORD:safe);e.setImeOptions(e.getImeOptions()|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);e.setSaveEnabled(false);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);e.setLayoutParams(p);return e;}
    private LinearLayout row(){LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.HORIZONTAL);return r;}
    private void button(LinearLayout parent,String text,int color,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(16);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setTextColor(palette.onAccent);b.setGravity(Gravity.CENTER);b.setPadding(dp(18),dp(12),dp(18),dp(12));b.setBackground(round(color,dp(16),color));b.setMinHeight(dp(52));parent.addView(b,new LinearLayout.LayoutParams(-1,-2));b.setOnClickListener(v->action.run());}
    private void secondaryButton(LinearLayout parent,String text,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(15);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setTextColor(palette.text);b.setGravity(Gravity.CENTER);b.setPadding(dp(18),dp(12),dp(18),dp(12));b.setBackground(round(palette.surface,dp(16),palette.border));b.setMinHeight(dp(50));parent.addView(b,new LinearLayout.LayoutParams(-1,-2));b.setOnClickListener(v->action.run());}
    private void addText(LinearLayout p,String s,int size,int color,boolean bold,int gravity){TextView t=label(s,size,color,bold);t.setGravity(gravity);t.setPadding(0,dp(4),0,dp(5));p.addView(t,new LinearLayout.LayoutParams(-1,-2));}
    private TextView label(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private void addSpace(LinearLayout p,int h){View v=new View(this);p.addView(v,new LinearLayout.LayoutParams(1,h));}
    private android.graphics.drawable.Drawable glass(int radius, int fill, int outline, boolean elevated) {
        int shine = Color.argb(palette.isDark() ? 13 : 24, 255, 255, 255);
        return new LiquidSurfaceDrawable(radius, fill, outline, shine, elevated);
    }

    private GradientDrawable round(int color,int radius,int stroke){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);if(stroke!=color)d.setStroke(dp(1),stroke);return d;}
    private GradientDrawable circle(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setShape(GradientDrawable.OVAL);return d;}

    private AlertDialog.Builder dialogBuilder() { return new AlertDialog.Builder(palette.dialogContext(this)); }

    private static final class ActionControl extends LinearLayout {
        TextView actionLabel;
        ActionControl(Context context){super(context);setOrientation(HORIZONTAL);}
    }

    private final class IconView extends View {
        private final String name;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        IconView(Context context,String name,int color){super(context);this.name=name;paint.setColor(color);paint.setStrokeWidth(2f);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void setTint(int color){paint.setColor(color);invalidate();}
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);float w=getWidth(),h=getHeight(),s=Math.min(w,h),cx=w/2f,cy=h/2f,u=s/24f;canvas.save();canvas.translate(cx-12*u,cy-12*u);canvas.scale(u,u);
            switch(name){
                case "search":canvas.drawCircle(10,10,6.5f,paint);canvas.drawLine(15,15,21,21,paint);break;
                case "add":canvas.drawLine(12,4,12,20,paint);canvas.drawLine(4,12,20,12,paint);break;
                case "lock":{Path shackle=new Path();shackle.moveTo(6,10);shackle.lineTo(6,7);shackle.cubicTo(6,1,18,1,18,7);shackle.lineTo(18,10);canvas.drawPath(shackle,paint);canvas.drawRoundRect(4,9,20,22,3,3,paint);canvas.drawCircle(12,15,1,paint);canvas.drawLine(12,16,12,18,paint);break;}
                case "shield":{Path path=new Path();path.moveTo(12,2);path.lineTo(21,5);path.lineTo(20,13);path.cubicTo(19,18,15,21,12,22);path.cubicTo(9,21,5,18,4,13);path.lineTo(3,5);path.close();canvas.drawPath(path,paint);canvas.drawLine(8,12,11,15,paint);canvas.drawLine(11,15,16,9,paint);break;}
                case "key":canvas.drawCircle(8,9,5,paint);canvas.drawLine(12,12,21,21,paint);canvas.drawLine(17,17,20,14,paint);canvas.drawLine(19,19,22,16,paint);break;
                case "eye":{Path eye=new Path();eye.moveTo(2,12);eye.cubicTo(6,5,18,5,22,12);eye.cubicTo(18,19,6,19,2,12);canvas.drawPath(eye,paint);canvas.drawCircle(12,12,3,paint);break;}
                case "settings":canvas.drawCircle(12,12,3,paint);canvas.drawCircle(12,12,8,paint);canvas.drawLine(12,1,12,4,paint);canvas.drawLine(12,20,12,23,paint);canvas.drawLine(1,12,4,12,paint);canvas.drawLine(20,12,23,12,paint);break;
                case "more":paint.setStyle(Paint.Style.FILL);canvas.drawCircle(5,12,1.5f,paint);canvas.drawCircle(12,12,1.5f,paint);canvas.drawCircle(19,12,1.5f,paint);paint.setStyle(Paint.Style.STROKE);break;
                case "star":
                case "star_filled": {
                    Path star = new Path();
                    for (int i = 0; i < 10; i++) {
                        double angle = Math.PI * i / 5.0 - Math.PI / 2;
                        float radius = i % 2 == 0 ? 9f : 4.2f;
                        float px = 12 + (float)Math.cos(angle) * radius;
                        float py = 12 + (float)Math.sin(angle) * radius;
                        if (i == 0) star.moveTo(px, py); else star.lineTo(px, py);
                    }
                    star.close();
                    if (name.equals("star_filled")) { paint.setStyle(Paint.Style.FILL); canvas.drawPath(star, paint); paint.setStyle(Paint.Style.STROKE); }
                    else canvas.drawPath(star, paint);
                    break;
                }
                case "globe":
                case "gmail": case "outlook": case "yahoo_mail": case "proton_mail": case "email":
                    canvas.drawCircle(12, 12, 9, paint); canvas.drawOval(7, 3, 17, 21, paint); canvas.drawLine(3, 12, 21, 12, paint); break;
                case "instagram": case "tiktok": case "facebook": case "discord": case "social":
                    canvas.drawRoundRect(3, 3, 21, 21, 5, 5, paint); canvas.drawCircle(12, 12, 4, paint); canvas.drawCircle(17, 7, 1, paint); break;
                case "microsoft": case "apple": case "account":
                    canvas.drawCircle(12, 8, 4, paint); canvas.drawArc(4, 12, 20, 24, 180, 180, false, paint); break;
                default:canvas.drawCircle(12,12,8,paint);
            }
            canvas.restore();
        }
    }
}
