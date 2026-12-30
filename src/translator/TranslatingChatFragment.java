package translator;

import arc.Core;
import arc.Input;
import arc.scene.ui.TextField;
import arc.util.Log;
import mindustry.Vars;
import mindustry.ui.fragments.ChatFragment;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Mobile-aware ChatFragment. On Android/iOS, vanilla chat uses a native text-input dialog instead
 * of the on-screen chat field, so the host's own messages bypass the desktop chat hook. This
 * subclass opens the same native dialog with a wrapped accept callback when hosting on mobile,
 * translating outgoing host chat before sending. Everything else is left to vanilla.
 */
public class TranslatingChatFragment extends ChatFragment{

    private final ClientTranslateHandler handler;

    private static final Field chatfieldField;
    private static final Field shownField;
    private static final Field scrollPosField;
    private static final Method sendMessageMethod;
    private static final boolean hookReady;

    static{
        Field cf = null;
        Field sf = null;
        Field sp = null;
        Method sm = null;
        try{
            cf = ChatFragment.class.getDeclaredField("chatfield");
            cf.setAccessible(true);
            sf = ChatFragment.class.getDeclaredField("shown");
            sf.setAccessible(true);
            try{
                sp = ChatFragment.class.getDeclaredField("scrollPos");
                sp.setAccessible(true);
            }catch(Throwable ignored){
                //Added after v160.8; optional.
            }
            sm = ChatFragment.class.getDeclaredMethod("sendMessage");
            sm.setAccessible(true);
        }catch(Throwable e){
            cf = null;
            sf = null;
            sp = null;
            sm = null;
            Log.warn("[Translator] Mobile chat fragment hook unavailable.", e);
        }
        chatfieldField = cf;
        shownField = sf;
        scrollPosField = sp;
        sendMessageMethod = sm;
        hookReady = cf != null && sf != null && sm != null;
    }

    public TranslatingChatFragment(ClientTranslateHandler handler){
        this.handler = handler;
    }

    @Override
    public void toggle(){
        if(!hookReady || !Vars.mobile || Vars.net == null || !Vars.net.server() || shown()
            || Core.input == null || Core.scene == null){
            super.toggle();
            return;
        }
        boolean opened = false;
        try{
            TextField chatfield = (TextField)chatfieldField.get(this);
            if(chatfield == null){
                super.toggle();
                return;
            }
            Core.scene.setKeyboardFocus(chatfield);
            shownField.setBoolean(this, true);
            opened = true;

            Input.TextInput input = new Input.TextInput();
            input.maxLength = 150;
            input.accepted = text -> {
                chatfield.setText(text);
                if(!handler.tryMobileHostChat(text)){
                    invokeSendMessage();
                    hide();
                    if(Core.input != null){
                        Core.input.setOnscreenKeyboardVisible(false);
                    }
                }
            };
            input.canceled = () -> {
                if(Core.scene != null){
                    Core.scene.setKeyboardFocus(null);
                }
                try{
                    shownField.setBoolean(this, false);
                }catch(Throwable ignored){
                }
                if(scrollPosField != null){
                    try{
                        scrollPosField.setInt(this, 0);
                    }catch(Throwable ignored){
                    }
                }
                invokeSendMessage();
                clearUploadImages();
            };
            Core.input.getTextInput(input);
        }catch(Throwable e){
            Log.warn("[Translator] Mobile chat hook failed; using vanilla input.", e);
            if(opened){
                try{
                    shownField.setBoolean(this, false);
                }catch(Throwable ignored){
                }
            }
            super.toggle();
        }
    }

    private void invokeSendMessage(){
        try{
            sendMessageMethod.invoke(this);
        }catch(Throwable e){
            Log.err("[Translator] Could not send mobile chat message.", e);
        }
    }

    private static void clearUploadImages(){
        try{
            Class<?> upload = Class.forName("mindustry.client.ui.UploadDialog");
            Object instance = upload.getField("INSTANCE").get(null);
            upload.getMethod("clearImages").invoke(instance);
        }catch(Throwable ignored){
            //Not present on older builds.
        }
    }
}
