package translator;

import arc.Input;
import arc.input.InputMultiplexer;
import arc.input.InputProcessor;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.input.KeyboardDevice;
import arc.math.geom.Vec2;
import arc.math.geom.Vec3;
import arc.struct.Seq;

/**
 * Thin {@link Input} proxy installed over {@code Core.input}. Everything is delegated to the
 * original backend; the only addition is intercepting mobile text-input dialogs opened by the
 * host's chat fragment so the host's own messages can be translated before they are sent.
 */
public class TranslatingInput extends Input{

    private final Input delegate;
    private final ClientTranslateHandler handler;

    public TranslatingInput(Input delegate, ClientTranslateHandler handler){
        this.delegate = delegate;
        this.handler = handler;
        //Copy the backend's protected state as well, so methods added/changed in newer
        //Mindustry/Arc builds still work through the base Input implementation.
        try{
            for(java.lang.reflect.Field field : Input.class.getDeclaredFields()){
                if(java.lang.reflect.Modifier.isStatic(field.getModifiers())){
                    continue;
                }
                field.setAccessible(true);
                field.set(this, field.get(delegate));
            }
        }catch(Throwable ignored){
        }
    }

    @Override
    public void getTextInput(TextInput input){
        if(input != null){
            handler.interceptTextInput(input);
        }
        delegate.getTextInput(input);
    }

    @Override
    public Vec2 mouseWorld(float x, float y){
        return delegate.mouseWorld(x, y);
    }

    @Override
    public Vec2 mouseScreen(float x, float y){
        return delegate.mouseScreen(x, y);
    }

    @Override
    public float mouseWorldX(){
        return delegate.mouseWorldX();
    }

    @Override
    public float mouseWorldY(){
        return delegate.mouseWorldY();
    }

    @Override
    public Vec2 mouseWorld(){
        return delegate.mouseWorld();
    }

    @Override
    public Vec2 mouse(){
        return delegate.mouse();
    }

    @Override
    public void setUseKeyboard(boolean use){
        delegate.setUseKeyboard(use);
    }

    @Override
    public boolean useKeyboard(){
        return delegate.useKeyboard();
    }

    @Override
    public int mouseX(){
        return delegate.mouseX();
    }

    @Override
    public int mouseX(int pointer){
        return delegate.mouseX(pointer);
    }

    @Override
    public int deltaX(){
        return delegate.deltaX();
    }

    @Override
    public int deltaX(int pointer){
        return delegate.deltaX(pointer);
    }

    @Override
    public int mouseY(){
        return delegate.mouseY();
    }

    @Override
    public int mouseY(int pointer){
        return delegate.mouseY(pointer);
    }

    @Override
    public int deltaY(){
        return delegate.deltaY();
    }

    @Override
    public int deltaY(int pointer){
        return delegate.deltaY(pointer);
    }

    @Override
    public boolean isTouched(){
        return delegate.isTouched();
    }

    @Override
    public boolean justTouched(){
        return delegate.justTouched();
    }

    @Override
    public int getTouches(){
        return delegate.getTouches();
    }

    @Override
    public boolean isTouched(int pointer){
        return delegate.isTouched(pointer);
    }

    @Override
    public float getPressure(){
        return delegate.getPressure();
    }

    @Override
    public float getPressure(int pointer){
        return delegate.getPressure(pointer);
    }

    @Override
    public boolean shift(){
        return delegate.shift();
    }

    @Override
    public boolean ctrl(){
        return delegate.ctrl();
    }

    @Override
    public boolean alt(){
        return delegate.alt();
    }

    @Override
    public boolean keyDown(KeyCode key){
        return delegate.keyDown(key);
    }

    @Override
    public boolean keyTap(KeyCode key){
        return delegate.keyTap(key);
    }

    @Override
    public boolean keyRelease(KeyCode key){
        return delegate.keyRelease(key);
    }

    @Override
    public float axis(KeyCode key){
        return delegate.axis(key);
    }

    @Override
    public boolean keyDown(KeyBind key){
        return delegate.keyDown(key);
    }

    @Override
    public boolean keyTap(KeyBind key){
        return delegate.keyTap(key);
    }

    @Override
    public boolean keyRelease(KeyBind key){
        return delegate.keyRelease(key);
    }

    @Override
    public float axis(KeyBind key){
        return delegate.axis(key);
    }

    @Override
    public float axisTap(KeyBind key){
        return delegate.axisTap(key);
    }

    @Override
    public boolean isShowingTextInput(){
        return delegate.isShowingTextInput();
    }

    @Override
    public void setOnscreenKeyboardVisible(boolean visible){
        delegate.setOnscreenKeyboardVisible(visible);
    }

    @Override
    public void vibrate(int millis){
        delegate.vibrate(millis);
    }

    @Override
    public void vibrate(long[] pattern, int repeat){
        delegate.vibrate(pattern, repeat);
    }

    @Override
    public void cancelVibrate(){
        delegate.cancelVibrate();
    }

    @Override
    public Vec3 getAccelerometer(){
        return delegate.getAccelerometer();
    }

    @Override
    public Vec3 getGyroscope(){
        return delegate.getGyroscope();
    }

    @Override
    public Vec3 getOrientation(){
        return delegate.getOrientation();
    }

    @Override
    public void getRotationMatrix(float[] matrix){
        delegate.getRotationMatrix(matrix);
    }

    @Override
    public long getCurrentEventTime(){
        return delegate.getCurrentEventTime();
    }

    @Override
    public void setCatch(KeyCode key, boolean catchKey){
        delegate.setCatch(key, catchKey);
    }

    @Override
    public boolean isCatch(KeyCode key){
        return delegate.isCatch(key);
    }

    @Override
    public void addProcessor(InputProcessor processor){
        delegate.addProcessor(processor);
    }

    @Override
    public void removeProcessor(InputProcessor processor){
        delegate.removeProcessor(processor);
    }

    @Override
    public Seq<InputProcessor> getInputProcessors(){
        return delegate.getInputProcessors();
    }

    @Override
    public InputMultiplexer getInputMultiplexer(){
        return delegate.getInputMultiplexer();
    }

    @Override
    public KeyboardDevice getKeyboard(){
        return delegate.getKeyboard();
    }

    @Override
    public boolean isPeripheralAvailable(Peripheral peripheral){
        return delegate.isPeripheralAvailable(peripheral);
    }

    @Override
    public int getRotation(){
        return delegate.getRotation();
    }

    @Override
    public Orientation getNativeOrientation(){
        return delegate.getNativeOrientation();
    }

    @Override
    public String getKeyName(KeyCode key){
        return delegate.getKeyName(key);
    }
}
