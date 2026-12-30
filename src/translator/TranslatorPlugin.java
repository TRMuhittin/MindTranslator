package translator;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.func.Cons;
import arc.graphics.Texture;
import arc.graphics.g2d.TextureRegion;
import arc.input.KeyCode;
import arc.math.geom.Vec2;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.CheckBox;
import arc.scene.ui.Dialog;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Log;
import arc.util.Strings;
import arc.util.serialization.JsonReader;
import arc.util.serialization.JsonValue;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.gen.Icon;
import mindustry.mod.Mod;
import mindustry.mod.Mods;
import mindustry.ui.Styles;

/**
 * Fully client-side chat translator. Outgoing chat is translated before it is
 * sent, incoming chat is translated before it is displayed; nothing runs on
 * servers.
 */
public class TranslatorPlugin extends Mod{

    private static final String[][] LANGS = {
        {"tr", "Turkish"},
        {"en", "English"},
        {"ru", "Russian"},
        {"de", "German"},
        {"fr", "French"},
        {"es", "Spanish"},
        {"it", "Italian"},
        {"pt", "Portuguese"},
        {"nl", "Dutch"},
        {"pl", "Polish"},
        {"uk", "Ukrainian"},
        {"el", "Greek"},
        {"ar", "Arabic"},
        {"zh", "Chinese"},
        {"ja", "Japanese"},
        {"ko", "Korean"},
        {"hi", "Hindi"},
        {"sv", "Swedish"},
        {"cs", "Czech"},
        {"fi", "Finnish"},
        {"no", "Norwegian"},
        {"id", "Indonesian"},
        {"th", "Thai"},
        {"ro", "Romanian"},
        {"bg", "Bulgarian"},
        {"vi", "Vietnamese"}
    };

    private static final Seq<String> LANG_CODES = Seq.with(LANGS).map(lang -> lang[0]);

    private static final Seq<String> TARGET_CODES = Seq.with("off").addAll(LANG_CODES);
    private static final Seq<String> SOURCE_CODES = Seq.with("auto").addAll(LANG_CODES);

    private static final String BUTTON_X_KEY = "mindtranslator.settingsButton.x";
    private static final String BUTTON_Y_KEY = "mindtranslator.settingsButton.y";

    private static TranslatorPlugin instance;

    final GoogleTranslator google = new GoogleTranslator();
    final DeepLTranslator deepl = new DeepLTranslator("");
    final LibreTranslator libre = new LibreTranslator("", "");
    final MyMemoryTranslator mymemory = new MyMemoryTranslator();
    volatile TranslatorConfig config;
    private Dialog settingsDialog;

    public static TranslatorPlugin get(){
        return instance;
    }

    /** Currently selected translation provider, reconfigured from live config. */
    public TranslatorProvider provider(){
        String p = config.provider == null ? "google" : config.provider;
        switch(p){
            case "deepl":
                deepl.setKey(config.apiKey);
                return deepl;
            case "libre":
                libre.configure(config.apiUrl, config.apiKey);
                return libre;
            case "mymemory":
                return mymemory;
            default:
                return google;
        }
    }

    /** Providers tried in order: the selected one first, then the others (skipping providers that cannot work without credentials). */
    public Seq<TranslatorProvider> providersInOrder(){
        Seq<TranslatorProvider> list = new Seq<>();
        TranslatorProvider chosen = provider();
        boolean libreUnconfigured = chosen == libre
            && (config.apiKey == null || config.apiKey.isBlank())
            && (config.apiUrl == null || config.apiUrl.isBlank());
        if((chosen != deepl || deepl.hasKey()) && !libreUnconfigured){
            list.add(chosen);
        }
        list.add(google);
        list.add(mymemory);
        if(!libreUnconfigured){
            list.add(libre);
        }
        if(deepl.hasKey()){
            list.add(deepl);
        }
        for(int i = 0; i < list.size; i++){
            for(int j = list.size - 1; j > i; j--){
                if(list.get(j) == list.get(i)){
                    list.remove(j);
                }
            }
        }
        return list;
    }

    /** Language index in the frozen protocol table (see TranslationMarker and README). */
    public static int langIndex(String code){
        return LANG_CODES.indexOf(code);
    }

    public static int langCount(){
        return LANG_CODES.size;
    }

    @Override
    public void init(){
        instance = this;
        config = loadConfig(getConfigFolder());
        Log.info("[Translator] Chat translation is " + (config.enabled ? "enabled" : "disabled") + ".");

        if(!Vars.headless){
            if(config.localDetection){
                LanguageDetector.warmUpAsync();
            }
            Events.on(ClientLoadEvent.class, event -> {
                buildUi();
                ClientTranslateHandler.install(TranslatorPlugin.this);
            });
        }
    }

    private void buildUi(){
        ImageButton button = createSettingsButton();
        button.setSize(Scl.scl(40f), Scl.scl(40f));
        button.addListener(new ButtonDragListener(button));

        final boolean[] positioned = {false};
        button.update(() -> {
            if(button.parent == null){
                return;
            }
            button.toFront();

            if(!positioned[0]){
                if(button.parent.getWidth() <= 0f || button.parent.getHeight() <= 0f){
                    return;
                }
                float defaultX = Scl.scl(12f);
                float defaultY = button.parent.getHeight() - button.getHeight() - Scl.scl(12f);
                float savedX = Core.settings.getFloat(BUTTON_X_KEY, Float.NaN);
                float savedY = Core.settings.getFloat(BUTTON_Y_KEY, Float.NaN);
                setButtonPosition(button, Float.isNaN(savedX) ? defaultX : savedX, Float.isNaN(savedY) ? defaultY : savedY);
                positioned[0] = true;
            }else{
                // Keep the button on screen after the window is resized.
                setButtonPosition(button, button.x, button.y);
            }
        });

        Vars.ui.hudGroup.addChild(button);
        Log.info("[Translator] Settings button added to HUD.");
    }

    /** White MindTranslator logo on the same black/hover-gray style as the old settings gear. */
    private static ImageButton createSettingsButton(){
        Mods.LoadedMod mod = Vars.mods.getMod(TranslatorPlugin.class);
        Texture icon = mod == null ? null : mod.iconTexture;
        if(icon != null){
            ImageButton button = new ImageButton(new TextureRegionDrawable(new TextureRegion(icon)), Styles.flati);
            button.resizeImage(Scl.scl(40f));
            return button;
        }
        return new ImageButton(Icon.settings, Styles.flati);
    }

    private class ButtonDragListener extends InputListener{
        final ImageButton button;
        final Vec2 start = new Vec2();
        final Vec2 current = new Vec2();
        float startButtonX;
        float startButtonY;
        boolean dragged;
        int activePointer = -1;

        ButtonDragListener(ImageButton button){
            this.button = button;
        }

        @Override
        public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode key){
            if(activePointer != -1){
                return false;
            }
            if(pointer == 0 && key != KeyCode.mouseLeft && key != KeyCode.unknown){
                return false;
            }
            activePointer = pointer;
            dragged = false;
            start.set(event.stageX, event.stageY);
            if(button.parent != null){
                button.parent.stageToLocalCoordinates(start);
            }
            startButtonX = button.x;
            startButtonY = button.y;
            return true;
        }

        @Override
        public void touchDragged(InputEvent event, float x, float y, int pointer){
            if(pointer != activePointer){
                return;
            }
            current.set(event.stageX, event.stageY);
            if(button.parent != null){
                button.parent.stageToLocalCoordinates(current);
            }
            float dx = current.x - start.x;
            float dy = current.y - start.y;
            float threshold = Scl.scl(5f);
            if(!dragged && dx * dx + dy * dy < threshold * threshold){
                return;
            }
            dragged = true;
            setButtonPosition(button, startButtonX + dx, startButtonY + dy);
        }

        @Override
        public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode key){
            if(pointer != activePointer){
                return;
            }
            activePointer = -1;
            if(dragged){
                Core.settings.put(BUTTON_X_KEY, button.x);
                Core.settings.put(BUTTON_Y_KEY, button.y);
            }else if(x >= 0f && y >= 0f && x <= button.getWidth() && y <= button.getHeight()){
                showSettingsDialog();
            }
        }
    }

    private static void setButtonPosition(ImageButton button, float x, float y){
        if(button.parent == null){
            return;
        }
        float maxX = Math.max(0f, button.parent.getWidth() - button.getWidth());
        float maxY = Math.max(0f, button.parent.getHeight() - button.getHeight());
        button.setPosition(Math.max(0f, Math.min(maxX, x)), Math.max(0f, Math.min(maxY, y)));
    }

    private void showSettingsDialog(){
        if(settingsDialog != null && settingsDialog.isShown()){
            settingsDialog.toFront();
            return;
        }

        Dialog menu = new Dialog("[gold]Translation Settings[]");
        settingsDialog = menu;
        menu.closeOnBack(menu::hide);

        // Work in unscaled units: Cell sizes/padding are multiplied by Scl automatically.
        float screenW = Core.graphics.getWidth() / Scl.scl();
        float screenH = Core.graphics.getHeight() / Scl.scl();
        float w = Math.min(700f, Math.max(200f, screenW - 28f));
        float h = Math.min(680f, Math.max(180f, screenH - 158f));
        float innerW = Math.max(120f, w - 40f);
        float fieldW = Math.min(innerW, 460f);

        Table content = new Table();
        content.top().left();
        content.margin(6f, 4f, 6f, 4f);

        CheckBox enable = new CheckBox("Translation enabled");
        enable.setChecked(config.enabled);
        enable.changed(() -> {
            config.enabled = enable.isChecked();
            saveConfig();
            showInfoToast("[green]Chat translation is now " + (config.enabled ? "enabled" : "disabled") + ".");
        });
        content.add(enable).left().padBottom(2f);
        content.row();

        if(isMindustryToolLoaded()){
            Label toolWarning = new Label("[orange]Warning:[] [lightgray]Mindustry Tool is installed and enabled. MindTranslator may conflict with it (chat translation, PlayerConnect or connections). If you have problems, disable Mindustry Tool or MindTranslator.[]");
            toolWarning.setWrap(true);
            toolWarning.setAlignment(Align.left);
            content.add(toolWarning).width(innerW).left().padTop(6f).padBottom(2f);
            content.row();
        }

        addHeading(content, "Translation provider", innerW, 10f);

        String currentProvider = config.provider == null ? "google" : config.provider;
        Label providerDesc = new Label(providerDescription(currentProvider), Styles.defaultLabel);
        providerDesc.setWrap(true);
        providerDesc.setAlignment(Align.left);

        String[][] providers = {
            {"google", "Google"},
            {"mymemory", "MyMemory"},
            {"deepl", "DeepL"},
            {"libre", "LibreTranslate"}
        };
        Table providerGrid = new Table();
        providerGrid.left().top();
        Seq<TextButton> providerButtons = new Seq<>();
        int providerCols = innerW >= 360f ? 2 : 1;
        float providerGap = 6f;
        float providerBtnW = (innerW - providerCols * providerGap) / providerCols;

        for(String[] p : providers){
            TextButton btn = new TextButton(p[1], Styles.flatTogglet);
            btn.setChecked(p[0].equals(currentProvider));
            btn.clicked(() -> {
                for(TextButton b : providerButtons){
                    b.setChecked(false);
                }
                btn.setChecked(true);
                config.provider = p[0];
                saveConfig();
                providerDesc.setText(providerDescription(p[0]));
                showInfoToast("[cyan]Translation provider: " + p[1] + ".");
            });
            providerButtons.add(btn);
            providerGrid.add(btn).size(providerBtnW, 44f).pad(providerGap / 2f);
            if(providerButtons.size % providerCols == 0){
                providerGrid.row();
            }
        }
        content.add(providerGrid).width(innerW).left();
        content.row();
        content.add(providerDesc).width(innerW).left().wrap().padTop(4f);
        content.row();

        content.add("[lightgray]API key (DeepL, or public LibreTranslate)[]").width(innerW).left().wrap().padTop(10f);
        content.row();
        TextField keyField = new TextField(config.apiKey);
        keyField.setMessageText("Paste your API key");
        keyField.changed(() -> {
            config.apiKey = keyField.getText().trim();
            saveConfig();
        });
        content.add(keyField).width(fieldW).height(42f).left().padTop(3f);
        content.row();

        content.add("[lightgray]LibreTranslate URL (leave empty for public instance)[]").width(innerW).left().wrap().padTop(8f);
        content.row();
        TextField urlField = new TextField(config.apiUrl);
        urlField.setMessageText("https://libretranslate.example.com/translate");
        urlField.changed(() -> {
            config.apiUrl = urlField.getText().trim();
            saveConfig();
        });
        content.add(urlField).width(fieldW).height(42f).left().padTop(3f);
        content.row();

        addHeading(content, "Languages", innerW, 14f);

        CheckBox localDetect = new CheckBox("Detect languages locally (offline)");
        localDetect.setChecked(config.localDetection);
        localDetect.changed(() -> {
            config.localDetection = localDetect.isChecked();
            if(config.localDetection){
                LanguageDetector.warmUpAsync();
            }
            saveConfig();
            showInfoToast(config.localDetection
                ? "[green]Language detection now runs locally when confident."
                : "[cyan]Language detection is handled by the translation provider.");
        });
        content.add(localDetect).left().padTop(2f).padBottom(2f);
        content.row();

        final int[] expandedPicker = {-1};
        final Seq<Runnable> collapsePickers = new Seq<>();

        langPicker(content, "Language my messages are translated to:", TARGET_CODES, config.target, innerW, 0, expandedPicker, collapsePickers, code -> {
            config.target = code;
            saveConfig();
            showInfoToast(code.equals("off")
                ? "[scarlet]Your messages will not be translated; they will appear as written."
                : "[green]Your messages will be translated to " + langName(code) + ".");
        });

        langPicker(content, "Language I write in:", SOURCE_CODES, config.source, innerW, 1, expandedPicker, collapsePickers, code -> {
            config.source = code;
            showInfoToast("[green]Your writing language is now " + langName(code) + ".");
            saveConfig();
        });

        langPicker(content, "Language incoming messages are translated to:", TARGET_CODES, config.othersTarget, innerW, 2, expandedPicker, collapsePickers, code -> {
            config.othersTarget = code;
            showInfoToast(code.equals("off")
                ? "[scarlet]Incoming messages will not be translated; they will appear in their original language."
                : "[green]Incoming messages will be translated to " + langName(code) + ".");
            saveConfig();
        });

        addHeading(content, "Behavior", innerW, 14f);

        Table minRow = new Table();
        minRow.left();
        minRow.add("Min. message length to translate:").growX().left().wrap();
        TextField minField = new TextField(String.valueOf(config.minLength));
        minField.setFilter(TextField.TextFieldFilter.digitsOnly);
        minField.changed(() -> {
            if(minField.getText().isEmpty()){
                return;
            }
            int value;
            try{
                value = Integer.parseInt(minField.getText());
            }catch(Exception e){
                return;
            }
            if(value < 1){
                value = 1;
            }
            config.minLength = value;
            saveConfig();
        });
        minRow.add(minField).width(78f).height(40f).right().padLeft(8f);
        content.add(minRow).width(innerW).left().padTop(2f);
        content.row();

        CheckBox labels = new CheckBox("Show language tags (TR\u2192EN)");
        labels.setChecked(config.showDetectedLang);
        labels.changed(() -> {
            config.showDetectedLang = labels.isChecked();
            saveConfig();
        });
        content.add(labels).left().padTop(8f);
        content.row();

        CheckBox serverSide = new CheckBox("Server already translates (mod stays passive)");
        serverSide.setChecked(config.serverTranslates);
        serverSide.changed(() -> {
            config.serverTranslates = serverSide.isChecked();
            saveConfig();
            showInfoToast(config.serverTranslates
                ? "[cyan]Passive mode: the server handles all translation; your messages are sent as written."
                : "[cyan]Active mode: the mod translates your messages and incoming ones.");
        });
        content.add(serverSide).left().padTop(8f);
        content.row();

        content.add("[orange]Tip:[] [lightgray]With local detection on, Auto detects offline when confident; short messages fall back to the provider. Selecting your language manually is most accurate.[]")
            .width(innerW).left().wrap().padTop(10f);
        content.row();

        ScrollPane outer = new ScrollPane(content, Styles.defaultPane);
        outer.setScrollingDisabled(true, false);
        outer.setFadeScrollBars(false);
        menu.cont.add(outer).width(w).height(h).pad(6f);

        float closeW = Math.min(220f, Math.max(100f, w - 40f));
        menu.buttons.defaults().size(closeW, 56f).pad(8f);
        menu.buttons.button("[scarlet]Close[]", Icon.cancel, menu::hide);
        menu.show();
    }

    private static boolean isMindustryToolLoaded(){
        if(Vars.mods == null){
            return false;
        }
        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod.enabled() && mod.meta != null && "mindustry-tool".equalsIgnoreCase(mod.meta.name)){
                return true;
            }
        }
        return false;
    }

    private static void addHeading(Table parent, String title, float innerW, float padTop){
        parent.add("[orange]" + title + "[]").width(innerW).left().padTop(padTop).padBottom(2f);
        parent.row();
    }

    private static String providerDescription(String id){
        switch(id == null ? "google" : id){
            case "mymemory":
                return "[lightgray]MyMemory - free, no API key required. Good fallback when Google is rate-limited.";
            case "deepl":
                return "[lightgray]DeepL - requires your own API key (free keys end in :fx).";
            case "libre":
                return "[lightgray]LibreTranslate - public instance needs an API key; self-hosted only needs a URL.";
            default:
                return "[lightgray]Google - free, no API key required. Default provider.";
        }
    }

    private void langPicker(Table parent, String title, Seq<String> codes, String current, float innerW, int index,
                            int[] expandedPicker, Seq<Runnable> collapsePickers, Cons<String> onSelect){
        parent.add(title).width(innerW).left().padTop(12f);
        parent.row();

        final String[] selected = {current};
        Table options = new Table();
        options.left().top();

        TextButton selector = new TextButton(selectorLabel(selected[0]), Styles.flatTogglet);
        selector.setChecked(false);

        Runnable collapse = () -> {
            selector.setChecked(false);
            if(options.getChildren().size > 0){
                options.clearChildren();
                options.invalidateHierarchy();
            }
            if(expandedPicker[0] == index){
                expandedPicker[0] = -1;
            }
        };
        collapsePickers.add(collapse);

        selector.clicked(() -> {
            boolean reopening = expandedPicker[0] != index;
            for(int i = 0; i < collapsePickers.size; i++){
                collapsePickers.get(i).run();
            }
            if(reopening){
                expandedPicker[0] = index;
                selector.setChecked(true);
                // Options live inside the same outer scroll pane, so there is never a nested scroll area.
                buildLangOptions(options, codes, selected[0], innerW, code -> {
                    selected[0] = code;
                    selector.setText(selectorLabel(code));
                    collapse.run();
                    parent.invalidateHierarchy();
                    onSelect.get(code);
                });
            }
            options.invalidateHierarchy();
            parent.invalidateHierarchy();
        });

        parent.add(selector).width(innerW).height(44f).left().padTop(4f);
        parent.row();
        parent.add(options).width(innerW).left();
        parent.row();
    }

    private static String selectorLabel(String code){
        return "[lightgray]Selected:[] " + labelFor(code);
    }

    private void buildLangOptions(Table options, Seq<String> codes, String current, float innerW, Cons<String> onPick){
        options.clearChildren();
        options.left().top();

        float gridPad = 3f;
        int cols = innerW >= 360f ? 3 : 2;
        float btnW = (innerW / cols) - gridPad * 2f;
        float btnH = 40f;

        Seq<TextButton> all = new Seq<>();
        for(int i = 0; i < codes.size; i++){
            String code = codes.get(i);
            TextButton btn = new TextButton(labelFor(code), Styles.flatTogglet);
            btn.setChecked(code.equals(current));
            btn.clicked(() -> {
                for(TextButton b : all){
                    b.setChecked(false);
                }
                btn.setChecked(true);
                onPick.get(code);
            });
            all.add(btn);
            options.add(btn).size(btnW, btnH).pad(gridPad);
            if((i + 1) % cols == 0){
                options.row();
            }
        }
    }

    private static String labelFor(String code){
        if(code.equals("off")){
            return "[scarlet]Off";
        }
        if(code.equals("auto")){
            return "[yellow]Auto";
        }
        return langName(code);
    }

    private static String langName(String code){
        if(code == null || code.isEmpty() || code.equals("auto")){
            return "Auto";
        }
        for(String[] lang : LANGS){
            if(lang[0].equals(code)){
                return lang[1];
            }
        }
        return code;
    }

    private void showInfoToast(String text){
        Vars.ui.showInfoToast(text, 4f);
    }

    private synchronized void saveConfig(){
        Fi file = getConfigFolder().child("config.json");
        String json = "{\n" +
            "  \"enabled\": " + config.enabled + ",\n" +
            "  \"target\": \"" + config.target + "\",\n" +
            "  \"source\": \"" + config.source + "\",\n" +
            "  \"othersTarget\": \"" + config.othersTarget + "\",\n" +
            "  \"minLength\": " + config.minLength + ",\n" +
            "  \"showDetectedLang\": " + config.showDetectedLang + ",\n" +
            "  \"serverTranslates\": " + config.serverTranslates + ",\n" +
            "  \"localDetection\": " + config.localDetection + ",\n" +
            "  \"provider\": \"" + (config.provider == null ? "google" : config.provider) + "\",\n" +
            "  \"apiKey\": \"" + escapeJson(config.apiKey) + "\",\n" +
            "  \"apiUrl\": \"" + escapeJson(config.apiUrl) + "\"\n" +
            "}";
        try{
            file.writeString(json, false);
        }catch(Throwable e){
            Log.err("[Translator] Could not save config.json.", e);
            try{
                if(Vars.ui != null){
                    Vars.ui.showInfoToast("[scarlet]Could not save settings: config.json is not writable.", 4f);
                }
            }catch(Throwable ignored){
            }
        }
    }

    private static String escapeJson(String value){
        if(value == null){
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for(int i = 0; i < value.length(); i++){
            char c = value.charAt(i);
            switch(c){
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private TranslatorConfig loadConfig(Fi configFolder){
        Fi file = configFolder.child("config.json");
        TranslatorConfig config = new TranslatorConfig();
        if(file.exists()){
            try{
                JsonValue value = new JsonReader().parse(file.readString());
                config.enabled = value.getBoolean("enabled", config.enabled);
                config.target = value.getString("target", config.target);
                config.source = value.getString("source", value.getString("writeLang", config.source));
                config.othersTarget = value.getString("othersTarget", value.getString("othersTargetLang", config.othersTarget));
                config.minLength = value.getInt("minLength", value.getInt("minMessageLength", config.minLength));
                config.showDetectedLang = value.getBoolean("showDetectedLang", config.showDetectedLang);
                config.serverTranslates = value.getBoolean("serverTranslates", config.serverTranslates);
                config.localDetection = value.getBoolean("localDetection", config.localDetection);
                config.provider = value.getString("provider", "google");
                config.apiKey = value.getString("apiKey", "");
                config.apiUrl = value.getString("apiUrl", "");
            }catch(Exception e){
                Log.err("[Translator] Could not read config.json, using default settings.", e);
            }
        }else{
            file.writeString("{\n" +
                "  \"enabled\": true,\n" +
                "  \"target\": \"off\",\n" +
                "  \"source\": \"auto\",\n" +
                "  \"othersTarget\": \"off\",\n" +
                "  \"minLength\": 3,\n" +
                "  \"showDetectedLang\": true,\n" +
                "  \"serverTranslates\": false,\n" +
                "  \"localDetection\": true,\n" +
                "  \"provider\": \"google\",\n" +
                "  \"apiKey\": \"\",\n" +
                "  \"apiUrl\": \"\"\n" +
                "}", false);
            Log.info("[Translator] config.json created with default settings.");
        }
        return config;
    }

    public static String clean(String text){
        if(text == null){
            return "";
        }
        if(text.length() >= 2){
            char c1 = text.charAt(text.length() - 2);
            char c2 = text.charAt(text.length() - 1);
            if(c1 >= 0xF80 && c1 <= 0x107F && c2 >= 0xF80 && c2 <= 0x107F){
                text = text.substring(0, text.length() - 2);
            }
        }
        StringBuilder sb = new StringBuilder(text.length());
        for(int i = 0; i < text.length(); i++){
            char c = text.charAt(i);
            if(c < 0x20 || (c >= 0x7F && c <= 0x9F)){
                continue;
            }
            if(Character.isHighSurrogate(c) || Character.isLowSurrogate(c)){
                if(Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))){
                    sb.append(c).append(text.charAt(++i));
                }
                continue;
            }
            switch(c){
                case 0x00A0:
                case 0x00AD:
                case 0x200B: case 0x200C: case 0x200D: case 0x200E: case 0x200F:
                case 0x202A: case 0x202B: case 0x202C: case 0x202D: case 0x202E:
                case 0x2060: case 0x2061: case 0x2062: case 0x2063: case 0x2064:
                case 0x2066: case 0x2067: case 0x2068: case 0x2069:
                case 0xFEFF:
                    continue;
            }
            if(c >= 0xFDD0 && c <= 0xFDEF || c >= 0xFFF0 && c <= 0xFFFF){
                continue;
            }
            sb.append(c);
        }
        return Strings.stripColors(sb.toString());
    }
}