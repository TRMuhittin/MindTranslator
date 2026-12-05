package translator;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.func.Cons;
import arc.scene.ui.CheckBox;
import arc.scene.ui.Dialog;
import arc.scene.ui.ImageButton;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Strings;
import arc.util.serialization.JsonReader;
import arc.util.serialization.JsonValue;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.gen.Icon;
import mindustry.mod.Mod;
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

    private static TranslatorPlugin instance;

    final GoogleTranslator google = new GoogleTranslator();
    final DeepLTranslator deepl = new DeepLTranslator("");
    final LibreTranslator libre = new LibreTranslator("", "");
    final MyMemoryTranslator mymemory = new MyMemoryTranslator();
    volatile TranslatorConfig config;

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
            Events.on(ClientLoadEvent.class, event -> {
                buildUi();
                ClientTranslateHandler.install(TranslatorPlugin.this);
            });
        }
    }

    private void buildUi(){
        ImageButton button = new ImageButton(Icon.settings, Styles.flati);
        button.setSize(Scl.scl(40f), Scl.scl(40f));
        button.clicked(() -> showSettingsDialog());
        button.update(() -> button.setPosition(Scl.scl(12f), Vars.ui.hudGroup.getHeight() - button.getHeight() - Scl.scl(12f)));
        Vars.ui.hudGroup.addChild(button);
        Log.info("[Translator] Settings button added to HUD.");
    }

    private void showSettingsDialog(){
        Dialog menu = new Dialog("[gold]Translation Settings[]");
        menu.closeOnBack(menu::hide);
        Table content = new Table();

        float w = Math.min(800f, Math.max(320f, Core.graphics.getWidth() / Scl.scl() - 48f));
        float h = Math.min(800f, Math.max(320f, Core.graphics.getHeight() / Scl.scl() - 160f));
        float pickerH = Math.min(360f, Math.max(120f, (h - 490f) / 3f));

        CheckBox enable = new CheckBox("Translation enabled");
        enable.setChecked(config.enabled);
        enable.changed(() -> {
            config.enabled = enable.isChecked();
            saveConfig();
            showInfoToast("[green]Chat translation is now " + (config.enabled ? "enabled" : "disabled") + ".");
        });
        content.add(enable).colspan(2).left().padBottom(10);
        content.row();

        content.add("[orange]Translation provider:[]").colspan(2).left().padTop(12);
        content.row();
        String[][] providers = {{"google", "Google (free, no key)"}, {"mymemory", "MyMemory (free, no key)"}, {"deepl", "DeepL (own key)"}, {"libre", "LibreTranslate (own/self-host)"}};
        Table providerRow = new Table();
        Seq<TextButton> providerButtons = new Seq<>();
        for(String[] p : providers){
            TextButton btn = new TextButton(p[1], Styles.flatTogglet);
            btn.setChecked(p[0].equals(config.provider));
            btn.clicked(() -> {
                for(TextButton b : providerButtons){
                    b.setChecked(false);
                }
                btn.setChecked(true);
                config.provider = p[0];
                saveConfig();
                showInfoToast("[cyan]Translation provider: " + p[1] + ".");
            });
            providerButtons.add(btn);
            providerRow.add(btn).size(Scl.scl(200f), Scl.scl(46f)).pad(4);
        }
        content.add(providerRow).colspan(2).left();
        content.row();

        content.add("API key (DeepL; required for public LibreTranslate):").left().padTop(12);
        TextField keyField = new TextField(config.apiKey);
        keyField.changed(() -> {
            config.apiKey = keyField.getText().trim();
            saveConfig();
        });
        content.add(keyField).width(Scl.scl(320f)).left().padTop(12).padLeft(8);
        content.row();

        content.add("LibreTranslate URL (empty = public instance):").left().padTop(12);
        TextField urlField = new TextField(config.apiUrl);
        urlField.changed(() -> {
            config.apiUrl = urlField.getText().trim();
            saveConfig();
        });
        content.add(urlField).width(Scl.scl(320f)).left().padTop(12).padLeft(8);
        content.row();

        langPicker(content, "Language my messages are translated to:", TARGET_CODES, config.target, pickerH, code -> {
            config.target = code;
            saveConfig();
            showInfoToast(code.equals("off")
                ? "[scarlet]Your messages will not be translated; they will appear as written."
                : "[green]Your messages will be translated to " + langName(code) + ".");
        });

        langPicker(content, "Language I write in:", SOURCE_CODES, config.source, pickerH, code -> {
            config.source = code;
            showInfoToast("[green]Your writing language is now " + langName(code) + ".");
            saveConfig();
        });

        langPicker(content, "Language incoming messages are translated to:", TARGET_CODES, config.othersTarget, pickerH, code -> {
            config.othersTarget = code;
            showInfoToast(code.equals("off")
                ? "[scarlet]Incoming messages will not be translated; they will appear in their original language."
                : "[green]Incoming messages will be translated to " + langName(code) + ".");
            saveConfig();
        });

        content.add("Min. message length to translate:").left().padTop(12);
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
        content.add(minField).width(Scl.scl(100f)).left().padTop(12).padLeft(8);
        content.row();

        CheckBox labels = new CheckBox("Show language tags (TR\u2192EN)");
        labels.setChecked(config.showDetectedLang);
        labels.changed(() -> {
            config.showDetectedLang = labels.isChecked();
            saveConfig();
        });
        content.add(labels).colspan(2).left().padTop(12);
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
        content.add(serverSide).colspan(2).left().padTop(12);
        content.row();

        content.add("[orange]Tip: 'Auto' language detection can rarely be wrong; selecting your language manually improves accuracy.")
            .colspan(2).wrap().width(Math.min(400f, w - 8f)).left().padTop(12);
        content.row();

        ScrollPane outer = new ScrollPane(content, Styles.defaultPane);
        outer.setScrollingDisabled(false, false);
        menu.cont.add(outer).width(w).height(h).pad(4);

        menu.buttons.defaults().size(Scl.scl(280f), Scl.scl(60f)).pad(8);
        menu.buttons.button("[scarlet]Close[]", Icon.cancel, menu::hide);
        menu.show();
    }

    private void langPicker(Table parent, String title, Seq<String> codes, String current, float pickerH, Cons<String> onSelect){
        parent.add(title).colspan(2).left().padTop(12);
        parent.row();

        float pw = Math.min(420f, Math.max(260f, Core.graphics.getWidth() / Scl.scl() - 96f));
        int cols = pw >= 400f ? 3 : 2;
        float btnW = (pw - 4f * cols - 4f) / cols;
        float btnH = Scl.scl(46f);

        Table grid = new Table();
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
                onSelect.get(code);
            });
            all.add(btn);
            grid.add(btn).size(btnW, btnH).pad(4);
            if((i + 1) % cols == 0){
                grid.row();
            }
        }

        ScrollPane pane = new ScrollPane(grid, Styles.defaultPane);
        pane.setScrollingDisabled(true, false);
        parent.add(pane).colspan(2).width(pw).height(pickerH).padTop(4);
        parent.row();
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
            "  \"provider\": \"" + (config.provider == null ? "google" : config.provider) + "\",\n" +
            "  \"apiKey\": \"" + escapeJson(config.apiKey) + "\",\n" +
            "  \"apiUrl\": \"" + escapeJson(config.apiUrl) + "\"\n" +
            "}";
        file.writeString(json, false);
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