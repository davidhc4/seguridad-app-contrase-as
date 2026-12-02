package com.davidhc4.seguridad;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.animation.ValueAnimator;
import android.app.ProgressDialog;
import android.content.Context;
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
            } else {unlocked=false;showLocked();}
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
        View generate=wideAction("key","Generar una contraseña",this::generatePassword);
        content.addView(generate,new LinearLayout.LayoutParams(-1,dp(54)));
        addSpace(content,dp(14));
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
        if(list==null || vault==null) return;
        list.removeAllViews(); List<Vault.Entry> entries;
        try { entries=vault.list(); if(entryCount!=null){int count=entries.size();entryCount.setText(count+(count==1?" elemento guardado":" elementos guardados"));} }
        catch(Exception e){ addText(list,"No se pudieron cargar las claves.",15,palette.muted,false,Gravity.CENTER); return; }
        int shown=0; String q=query.toLowerCase(Locale.ROOT).trim();
        for(Vault.Entry entry:entries) {
            if(!q.isEmpty() && !(entry.label.toLowerCase(Locale.ROOT).contains(q)||entry.username.toLowerCase(Locale.ROOT).contains(q))) continue;
            shown++; LinearLayout card=card();
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2); cp.bottomMargin=dp(10); list.addView(card,cp);
            LinearLayout head=row(); head.setGravity(Gravity.CENTER_VERTICAL);
            View mark=initialBadge(entry.label);head.addView(mark,new LinearLayout.LayoutParams(dp(44),dp(44)));
            LinearLayout info=new LinearLayout(this);info.setOrientation(LinearLayout.VERTICAL);
            addText(info,entry.label,16,palette.text,true,Gravity.START);
            addText(info,entry.username.isEmpty()?"Sin usuario":entry.username,13,palette.muted,false,Gravity.START);
            LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(0,-2,1);ip.leftMargin=dp(12);head.addView(info,ip);
            View more=iconButton("more","Más opciones para "+entry.label);more.setOnClickListener(v->entryMenu(entry));head.addView(more);card.addView(head);
            View divider=new View(this);divider.setBackgroundColor(palette.border);LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(-1,dp(1));dp.topMargin=dp(14);dp.bottomMargin=dp(10);card.addView(divider,dp);
            TextView secret=label("",14,palette.text,false);secret.setVisibility(View.GONE);secret.setPadding(dp(4),dp(4),dp(4),dp(10));card.addView(secret);
            ActionControl reveal=wideAction("eye","Mostrar contraseña",null);card.addView(reveal,new LinearLayout.LayoutParams(-1,dp(42)));
            final boolean[] visible = {false};
            reveal.setOnClickListener(v -> { visible[0] = !visible[0];secret.setText(visible[0]?entry.password:"");secret.setVisibility(visible[0]?View.VISIBLE:View.GONE);reveal.actionLabel.setText(visible[0]?"Ocultar contraseña":"Mostrar contraseña");reveal.setContentDescription(visible[0]?"Ocultar contraseña":"Mostrar contraseña"); });
        }
        if(shown==0) addEmptyState(q.isEmpty());
    }

    private void entryMenu(Vault.Entry e) {
        if (!unlocked) return;
        String[] options={"Editar","Eliminar"};
        AlertDialog menu=new AlertDialog.Builder(palette.dialogContext(this)).setTitle(e.label).setItems(options,(d,w)->{
            if (!unlocked) return;
            if(w==0) editEntry(e);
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

    private void editEntry(Vault.Entry original) { editEntry(original, null); }

    private void editEntry(Vault.Entry original, String generatedPassword) {
        LinearLayout form=new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(22),dp(8),dp(22),0);
        EditText title=field("Nombre (por ejemplo, Correo)",original==null?"":original.label,false);
        EditText user=field("Usuario o correo",original==null?"":original.username,false);
        EditText pass=field("Contraseña",generatedPassword != null ? generatedPassword : original==null?"":original.password,true);
        form.addView(title); form.addView(user); form.addView(pass);
        AlertDialog dialog=new AlertDialog.Builder(palette.dialogContext(this)).setTitle(original==null?"Nueva clave":"Editar clave").setView(form)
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
        SeekBar size=new SeekBar(this);size.setMax(48);size.setProgress(16);TextView value=label("Longitud: 24",14,palette.muted,false);
        EditText generated=field("Contraseña generada",PasswordGenerator.generate(24),true);box.addView(value);box.addView(size);box.addView(generated);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean u){int length=p+8;value.setText("Longitud: "+length);generated.setText(PasswordGenerator.generate(length));}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        AlertDialog generator=new AlertDialog.Builder(palette.dialogContext(this)).setTitle("Generador seguro").setView(box).setNegativeButton("Cerrar",null).setPositiveButton("Usar en una clave",(d,w)->editEntry(null, generated.getText().toString())).setNeutralButton("Regenerar",null).create();
        generator.setOnShowListener(v->{generator.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);sensitiveFields.add(generated);secretDialogs.add(generator);generator.getButton(-3).setOnClickListener(w->generated.setText(PasswordGenerator.generate(size.getProgress()+8)));});
        generator.setOnDismissListener(d->{generated.setText("");sensitiveFields.remove(generated);secretDialogs.remove(generator);activeDialogs.remove(generator);});
        activeDialogs.add(generator);
        generator.show();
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
                default:canvas.drawCircle(12,12,8,paint);
            }
            canvas.restore();
        }
    }
}
