package translator;

import arc.func.Cons;
import arc.func.Cons2;
import arc.func.Prov;
import arc.net.Server.ServerConnectFilter;
import arc.struct.IntMap;
import arc.struct.ObjectIntMap;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.gen.SendChatMessageCallPacket;
import mindustry.gen.SendMessageCallPacket2;
import mindustry.net.Host;
import mindustry.net.Net;
import mindustry.net.Net.NetProvider;
import mindustry.net.NetConnection;
import mindustry.net.Packet;
import mindustry.net.Streamable.StreamBuilder;

import java.lang.reflect.Field;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Delegating {@link Net} proxy installed over Vars.net while on a client.
 * All state and behaviour is forwarded to the original instance; only exact
 * vanilla chat packets (SendChatMessageCallPacket / SendMessageCallPacket2)
 * are intercepted. Subclasses registered by other mods (e.g. Mindustry Tool)
 * pass through untouched so both mods can hook the same traffic.
 *
 * Reflection compatibility: external tools (e.g. Mindustry Tool) read vanilla
 * {@link Net} fields via {@code getDeclaredField} on the runtime class of
 * Vars.net. This class therefore mirrors every field of the vanilla
 * {@link Net} class; values are copied from the original instance/class at
 * install time and kept in sync where state changes.
 */
public class TranslatingNet extends Net{

    private final Net delegate;

    private static boolean staticsCopied;

    private static Seq<Prov<? extends Packet>> packetProvs;
    private static Seq<Class<? extends Packet>> packetClasses;
    private static ObjectIntMap<Class<?>> packetToId;
    private static int packetIdAssetStream;
    private static int packetIdWorldStream;
    private static int packetIdTextureStream;

    private boolean server;
    private boolean active;
    private boolean clientLoaded;
    private StreamBuilder currentStream;
    private Seq<Packet> packetQueue;
    private ObjectMap<Class<?>, Cons> clientListeners;
    private ObjectMap<Class<?>, Cons2<NetConnection, Object>> serverListeners;
    private IntMap<StreamBuilder> streams;
    private ExecutorService pingExecutor;
    private volatile NetProvider provider;
    private volatile NetProvider lastSyncedProvider;

    public TranslatingNet(Net delegate){
        super(providerOf(delegate));
        this.delegate = delegate;
        copyMirrors(delegate);
        lastSyncedProvider = this.provider;
    }

    @Override
    public void handleException(Throwable e){
        Log.err("[Translator] Net.handleException", e);
        delegate.handleException(e);
    }

    @Override
    public void showError(Throwable e){
        Log.err("[Translator] Net.showError", e);
        delegate.showError(e);
    }

    @Override
    public void setClientLoaded(boolean loaded){
        syncProvider();
        delegate.setClientLoaded(loaded);
        syncState();
    }

    @Override
    public void setClientConnected(){
        syncProvider();
        delegate.setClientConnected();
        syncState();
    }

    @Override
    public void connect(String ip, int port, Runnable success){
        syncProvider();
        delegate.connect(ip, port, success);
        syncState();
    }

    @Override
    public void host(int port) throws java.io.IOException{
        syncProvider();
        delegate.host(port);
        syncState();
    }

    @Override
    public void closeServer(){
        syncProvider();
        delegate.closeServer();
        syncState();
    }

    @Override
    public void reset(){
        syncProvider();
        delegate.reset();
        syncState();
    }

    @Override
    public void disconnect(){
        syncProvider();
        delegate.disconnect();
        syncState();
    }

    @Override
    public void discoverServers(Cons<Host> cons, Runnable done){
        syncProvider();
        delegate.discoverServers(cons, done);
    }

    @Override
    public Iterable<NetConnection> getConnections(){
        syncProvider();
        return delegate.getConnections();
    }

    @Override
    public void send(Object object, boolean reliable){
        syncProvider();
        // subclasses matter: other mods (e.g. Mindustry Tool) replace packet providers
        // with subclasses of the vanilla chat packets, so an exact class check misses them
        if(client() && object instanceof SendChatMessageCallPacket){
            ClientTranslateHandler.onSend((SendChatMessageCallPacket)object, reliable);
        }else{
            delegate.send(object, reliable);
        }
    }

    /** Sends through the original Net without running chat interception again. */
    public void sendUntranslated(Object object, boolean reliable){
        syncProvider();
        delegate.send(object, reliable);
    }

    @Override
    public void send(Object object, Iterable<NetConnection> connections, boolean reliable){
        syncProvider();
        delegate.send(object, connections, reliable);
    }

    @Override
    public void sendExcept(NetConnection except, Object object, boolean reliable){
        syncProvider();
        delegate.sendExcept(except, object, reliable);
    }

    @Override
    public @Nullable StreamBuilder getCurrentStream(){
        return delegate.getCurrentStream();
    }

    @Override
    public <T> void handleClient(Class<T> type, Cons<T> listener){
        delegate.handleClient(type, listener);
    }

    @Override
    public <T> void handleServer(Class<T> type, Cons2<NetConnection, T> listener){
        delegate.handleServer(type, listener);
    }

    @Override
    public void handleClientReceived(Packet object){
        syncProvider();

        // use instanceof, not an exact class check: Mindustry Tool's PacketReplacer swaps the
        // packet provider for a subclass (SendTranslatedMessageCallPacket2), which would
        // otherwise bypass this handler entirely
        if(object instanceof SendMessageCallPacket2){
            if(!object.allow(false)){
                return;
            }
            boolean loaded = Boolean.TRUE.equals(valueOf(delegate, "clientLoaded"));
            if(!loaded && object.getPriority() != 2){
                // Preserve vanilla behavior: queue the packet until the client has loaded.
                delegate.handleClientReceived(object);
                return;
            }
            object.handled();
            SendMessageCallPacket2 msg = (SendMessageCallPacket2)object;
            try{
                ClientTranslateHandler.onReceive(msg);
            }catch(Throwable e){
                Log.err("[Translator] Incoming chat handler failed; delivering the raw message.", e);
                ClientTranslateHandler.deliverRaw(msg);
            }
            return;
        }
        delegate.handleClientReceived(object);
    }

    @Override
    public void handleServerReceived(NetConnection connection, Packet object){
        syncProvider();
        if(object instanceof SendChatMessageCallPacket && connection != null
            && (connection.hasConnected || object.getPriority() == 2) && object.allow(true)){
            SendChatMessageCallPacket chat = (SendChatMessageCallPacket)object;
            try{
                // Decode the message so the host-side handler can inspect it; vanilla
                // handles the packet again after our optional re-translation.
                chat.handled();
            }catch(Throwable e){
                Log.err("[Translator] Failed to parse incoming chat packet.", e);
                delegate.handleServerReceived(connection, object);
                return;
            }
            if(ClientTranslateHandler.onServerChat(connection, chat, () -> delegate.handleServerReceived(connection, object))){
                return;
            }
        }
        delegate.handleServerReceived(connection, object);
    }

    @Override
    public void setConnectFilter(@Nullable ServerConnectFilter filter){
        syncProvider();
        delegate.setConnectFilter(filter);
    }

    @Override
    public @Nullable ServerConnectFilter getConnectFilter(){
        syncProvider();
        return delegate.getConnectFilter();
    }

    @Override
    public void pingHost(String address, int port, Cons<Host> valid, Cons<Exception> failed){
        syncProvider();
        delegate.pingHost(address, port, valid, failed);
    }

    @Override
    public boolean active(){
        syncProvider();
        return delegate.active();
    }

    @Override
    public boolean server(){
        syncProvider();
        return delegate.server();
    }

    @Override
    public boolean client(){
        syncProvider();
        return delegate.client();
    }

    @Override
    public void dispose(){
        syncProvider();
        delegate.dispose();
    }

    //------------------------------------------------------------------------
    // reflection mirrors
    //------------------------------------------------------------------------

    private void copyMirrors(Net delegate){
        try{
            if(!staticsCopied){
                packetProvs = staticValue("packetProvs");
                packetClasses = staticValue("packetClasses");
                packetToId = staticValue("packetToId");
                Integer asset = staticValue("packetIdAssetStream");
                Integer world = staticValue("packetIdWorldStream");
                Integer texture = staticValue("packetIdTextureStream");
                if(asset != null){
                    packetIdAssetStream = asset;
                }
                if(world != null){
                    packetIdWorldStream = world;
                }
                if(texture != null){
                    packetIdTextureStream = texture;
                }
                staticsCopied = true;
            }
            server = valueOf(delegate, "server");
            active = valueOf(delegate, "active");
            clientLoaded = valueOf(delegate, "clientLoaded");
            currentStream = valueOf(delegate, "currentStream");
            packetQueue = valueOf(delegate, "packetQueue");
            clientListeners = valueOf(delegate, "clientListeners");
            serverListeners = valueOf(delegate, "serverListeners");
            streams = valueOf(delegate, "streams");
            pingExecutor = valueOf(delegate, "pingExecutor");
            provider = valueOf(delegate, "provider");
        }catch(Exception e){
            arc.util.Log.info("[Translator] Net field mirror copy failed.", e);
        }
    }

    /** Re-reads the mutable boolean mirrors after a state change on the delegate. */
    private void syncState(){
        try{
            server = valueOf(delegate, "server");
            active = valueOf(delegate, "active");
            clientLoaded = valueOf(delegate, "clientLoaded");
        }catch(Exception e){
            // mirrors stay at their last good values
        }
    }

    /**
     * External mods (e.g. Mindustry Tool's PlayerConnect) swap the provider with
     * Reflect.set(Vars.net, "provider", newProvider). Because this proxy shadows
     * the vanilla field, that write lands on our mirror only; apply it to the
     * original Net instance (and the superclass field) before delegating calls.
     */
    private void syncProvider(){
        NetProvider current = this.provider;
        if(current == null || current == lastSyncedProvider){
            return;
        }
        NetProvider previous = lastSyncedProvider;
        lastSyncedProvider = current;
        if(previous != null && previous != current){
            Log.debug("[Translator] Net provider changed: " + previous.getClass().getSimpleName()
                + " -> " + current.getClass().getSimpleName());
        }
        try{
            if(!setValue(delegate, "provider", current)){
                Log.err("[Translator] Could not locate Net.provider on the original Net instance.");
            }
            Field superField = Net.class.getDeclaredField("provider");
            superField.setAccessible(true);
            superField.set(this, current);
        }catch(Exception e){
            Log.err("[Translator] Failed to apply Net provider change.", e);
        }
    }

    private static boolean setValue(Object target, String name, Object value){
        try{
            for(Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()){
                try{
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    f.set(target, value);
                    return true;
                }catch(NoSuchFieldException e){
                    //keep walking up
                }
            }
        }catch(Exception e){
            Log.err("[Translator] Failed to set Net.'" + name + "' by reflection.", e);
        }
        return false;
    }

    /** The original instance's provider, used as this class's super() provider so field reads up the class chain still see it. */
    private static NetProvider providerOf(Net delegate){
        return valueOf(delegate, "provider");
    }

    @SuppressWarnings("unchecked")
    private static <T> T staticValue(String name){
        try{
            Field f = Net.class.getDeclaredField(name);
            f.setAccessible(true);
            return (T)f.get(null);
        }catch(Exception e){
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T valueOf(Net net, String name){
        //walk the class hierarchy: Vars.net may be a subclass (other mods' proxies), so a field
        //declared on a superclass must still be found
        for(Class<?> c = net.getClass(); c != null && c != Object.class; c = c.getSuperclass()){
            try{
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return (T)f.get(net);
            }catch(NoSuchFieldException e){
                //not declared here, keep walking up
            }catch(Exception e){
                return null;
            }
        }
        return null;
    }
}