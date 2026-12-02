package emu.grasscutter.scripts;

import emu.grasscutter.*;
import emu.grasscutter.config.Configuration;
import emu.grasscutter.game.dungeons.challenge.enums.*;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.scripts.constants.*;
import emu.grasscutter.scripts.data.SceneMeta;
import emu.grasscutter.scripts.serializer.*;
import emu.grasscutter.utils.FileUtils;
import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import javax.script.*;
import lombok.Getter;
import org.luaj.vm2.*;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.luaj.vm2.script.*;

public class ScriptLoader {
    private static ScriptEngineManager sm;
    @Getter private static LuaScriptEngine engine;
    @Getter private static Serializer serializer;
    @Getter private static ScriptLib scriptLib;
    @Getter private static LuaValue scriptLibLua;
    /** suggest GC to remove it if the memory is less */
    private static Map<String, SoftReference<String>> scriptSources = new ConcurrentHashMap<>();

    private static Map<String, SoftReference<CompiledScript>> scriptsCache =
            new ConcurrentHashMap<>();
    /** sceneId - SceneMeta */
    private static Map<Integer, SoftReference<SceneMeta>> sceneMetaCache = new ConcurrentHashMap<>();

    private static final Set<String> SIGNORA_GROUP_SCRIPTS = Set.of(
            "Scene/20114/scene20114_group220114001.lua",
            "Scene/20115/scene20115_group220115001.lua");
    private static final Pattern SIGNORA_REQUIRE = Pattern.compile(
            "(?m)^\\h*require\\h+[\"'](V2_1/Boss_LaSignora)[\"']\\h*\\r?$");

    private static final Set<String> WIND_FIELD_GROUP_SCRIPTS = Set.of(
            "Scene/47021/scene47021_group247021001.lua",
            "Scene/47022/scene47022_group247022002.lua",
            "Scene/47023/scene47023_group247023001.lua",
            "Scene/47024/scene47024_group247024001.lua",
            "Scene/47025/scene47025_group247025001.lua");
    private static final Pattern WIND_FIELD_REQUIRE = Pattern.compile(
            "(?m)^\\h*require\\h+[\"'](V3_1/Activity_WindMaze(?:_Normal|_Battle)?)[\"']\\h*\\r?$");

    // The black-smoke observation and death-field libraries read its group's local base_info / defs_miscs, so it has to
    // be compiled into the group script instead of being loaded as a separate chunk.
    private static final Pattern DEATH_ZONE_REQUIRE = Pattern.compile(
            "(?m)^\\h*require\\h+[\"'](V3_0/(?:DeathZoneObservation|DeathFieldStandard))[\"']\\h*\\r?$");

    private static final Pattern SEA_LANTERN_PARKOUR_REQUIRE = Pattern.compile(
            "(?m)^\\h*require\\h+[\"'](V3_4/Activity_SeaLampParkour)[\"']\\h*\\r?$");

    private static final AtomicReference<Bindings> currentBindings = new AtomicReference<>(null);
    // All scene scripts share one Lua globals table; evaluation and calls are serialized on this lock
    // because each of them redirects that table to a particular group's bindings.
    private static final Object LUA_LOCK = new Object();
    private static java.lang.reflect.Constructor<?> bindingsMetatableCtor;
    private static final AtomicReference<ScriptContext> currentContext = new AtomicReference<>(null);

    /** Initializes the script engine. */
    public static synchronized void init() throws Exception {
        if (sm != null) {
            throw new Exception("Script loader already initialized");
        }

        // Create script engine
        ScriptLoader.sm = new ScriptEngineManager();
        var engine = ScriptLoader.engine = (LuaScriptEngine) sm.getEngineByName("luaj");
        ScriptLoader.serializer = new LuaSerializer();

        // Set the Lua context.
        var ctx = new LuajContext(true, false);
        ctx.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        engine.setContext(ctx);

        // Set the 'require' function handler.
        ctx.globals.set("require", new RequireFunction());

        addEnumByIntValue(ctx, EntityType.values(), "EntityType");
        addEnumByIntValue(ctx, QuestState.values(), "QuestState");
        addEnumByIntValue(ctx, ElementType.values(), "ElementType");

        addEnumByOrdinal(ctx, GroupKillPolicy.values(), "GroupKillPolicy");
        addEnumByOrdinal(ctx, SealBattleType.values(), "SealBattleType");
        addEnumByOrdinal(ctx, FatherChallengeProperty.values(), "FatherChallengeProperty");
        addEnumByOrdinal(ctx, ChallengeEventMarkType.values(), "ChallengeEventMarkType");
        addEnumByOrdinal(ctx, VisionLevelType.values(), "VisionLevelType");

        ctx.globals.set(
                "EventType",
                CoerceJavaToLua.coerce(
                        new EventType())); // TODO - make static class to avoid instantiating a new class every
        // scene
        ctx.globals.set("GadgetState", CoerceJavaToLua.coerce(new ScriptGadgetState()));
        ctx.globals.set("RegionShape", CoerceJavaToLua.coerce(new ScriptRegionShape()));

        scriptLib = new ScriptLib();
        scriptLibLua = CoerceJavaToLua.coerce(scriptLib);
        ctx.globals.set("ScriptLib", scriptLibLua);
    }

    private static <T extends Enum<T>> void addEnumByOrdinal(
            LuajContext ctx, T[] enumArray, String name) {
        LuaTable table = new LuaTable();
        Arrays.stream(enumArray)
                .forEach(
                        e -> {
                            table.set(e.name(), e.ordinal());
                            table.set(e.name().toUpperCase(), e.ordinal());
                        });
        ctx.globals.set(name, table);
    }

    private static <T extends Enum<T> & IntValueEnum> void addEnumByIntValue(
            LuajContext ctx, T[] enumArray, String name) {
        LuaTable table = new LuaTable();
        Arrays.stream(enumArray)
                .forEach(
                        e -> {
                            table.set(e.name(), e.getValue());
                            table.set(e.name().toUpperCase(), e.getValue());
                        });
        ctx.globals.set(name, table);
    }

    public static <T> Optional<T> tryGet(SoftReference<T> softReference) {
        try {
            return Optional.ofNullable(softReference.get());
        } catch (NullPointerException npe) {
            return Optional.empty();
        }
    }

    /**
     * Performs a smart evaluation. This allows for 'require' to work.
     *
     * @param script The script to evaluate.
     * @param bindings The bindings to use.
     * @return The result of the evaluation.
     */
    public static Object eval(CompiledScript script, Bindings bindings) throws ScriptException {
        synchronized (LUA_LOCK) {
            // Set the current bindings.
            currentBindings.set(bindings);
            // Evaluate the script.
            var result = script.eval(bindings);
            // Clear the current bindings.
            currentBindings.set(null);

            return result;
        }
    }

    /**
     * Runs a call with the given group's own globals installed.
     *
     * <p>Every scene script is evaluated against one shared Lua globals table whose lookups are
     * redirected to the bindings of the script evaluated last. A group function that calls another
     * function of its own group (a helper used by a trigger condition, for example) therefore looked
     * the name up in whichever group was loaded last and failed with "attempt to call nil". The
     * caller's bindings are installed for the duration of the call and restored afterwards.
     */
    public static <T> T withBindings(Bindings bindings, java.util.function.Supplier<T> call) {
        synchronized (LUA_LOCK) {
            var globals = ((LuajContext) engine.getContext()).globals;
            var previous = globals.getmetatable();
            globals.setmetatable(bindingsMetatable(bindings));
            try {
                return call.get();
            } finally {
                globals.setmetatable(previous);
            }
        }
    }

    private static LuaValue bindingsMetatable(Bindings bindings) {
        try {
            if (bindingsMetatableCtor == null) {
                var cls = Class.forName("org.luaj.vm2.script.LuaScriptEngine" + "$" + "BindingsMetatable");
                var ctor = cls.getDeclaredConstructor(Bindings.class);
                ctor.setAccessible(true);
                bindingsMetatableCtor = ctor;
            }
            return (LuaValue) bindingsMetatableCtor.newInstance(bindings);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Lua bindings metatable unavailable", e);
        }
    }

    static final class RequireFunction extends OneArgFunction {
        @Override
        public LuaValue call(LuaValue arg) {
            // Resolve the script path.
            var scriptName = arg.checkjstring();
            var scriptPath = "Common/" + scriptName + ".lua";

            // Load & compile the script.
            var script = ScriptLoader.getScript(scriptPath);
            if (script == null) {
                return LuaValue.NONE;
            }

            // Append the script to the context.
            try {
                var bindings = currentBindings.get();

                if (bindings != null) {
                    ScriptLoader.eval(script, bindings);
                } else {
                    script.eval();
                }
            } catch (Exception exception) {
                if (DebugConstants.LOG_MISSING_LUA_SCRIPTS) {
                    Grasscutter.getLogger()
                            .error("Loading script {} failed! - {}", scriptPath, exception.getLocalizedMessage());
                }
            }

            // TODO: What is the proper return value?
            return LuaValue.NONE;
        }
    }

    /**
     * Loads the sources of a script.
     *
     * @param path The path of the script.
     * @return The sources of the script.
     */
    public static String readScript(String path) {
        return readScript(path, false);
    }

    /**
     * Loads the sources of a script.
     *
     * @param path The path of the script.
     * @param useAbsPath Use path as-is; don't look under Scripts resources.
     * @return The sources of the script.
     */
    public static String readScript(String path, boolean useAbsPath) {
        // Check if the path is cached.
        var cached = ScriptLoader.tryGet(ScriptLoader.scriptSources.get(path));
        if (cached.isPresent()) {
            return cached.get();
        }

        // Attempt to load the script.
        var scriptPath = useAbsPath ? Paths.get(path) : FileUtils.getScriptPath(path);
        if (!Files.exists(scriptPath)) {
            Grasscutter.getLogger().debug("Could not find script at path {}", path);
            return null;
        }

        try {
            var source = Files.readString(scriptPath);
            ScriptLoader.scriptSources.put(path, new SoftReference<>(source));

            return source;
        } catch (IOException exception) {
            Grasscutter.getLogger()
                    .error("Loading script {} failed! - {}", path, exception.getLocalizedMessage());
            return null;
        }
    }

    public static boolean usesSignoraGroupScope(String path) {
        return SIGNORA_GROUP_SCRIPTS.contains(path);
    }

    private static boolean usesDeathZoneModule(String path) {
        if (!path.startsWith("Scene/")) return false;
        var source = ScriptLoader.readScript(path);
        return source != null && DEATH_ZONE_REQUIRE.matcher(source).find();
    }

    private static CompiledScript compileWithGroupModules(String path, Pattern imports, String locals) throws ScriptException {
        var source = ScriptLoader.readScript(path);
        if (source == null) {
            return null;
        }
        // Shared callbacks close over local definitions in their scene group.
        var matches = imports.matcher(source);
        var output = new StringBuilder();
        int offset = 0;
        while (matches.find()) {
            var moduleName = matches.group(1);
            var module = ScriptLoader.readScript("Common/" + moduleName + ".lua");
            if (module == null) {
                throw new ScriptException("Missing shared scene module " + moduleName);
            }
            output.append(source, offset, matches.start());
            if (offset == 0) {
                output.append(locals);
            }
            output.append(module).append('\n');
            offset = matches.end();
        }
        return engine.compile(output.append(source, offset, source.length()).toString());
    }

    /**
     * Fetches a script and compiles it, or uses the cached varient.
     *
     * @param path The path of the script.
     * @return The compiled script.
     */
    public static CompiledScript getScript(String path) {
        return getScript(path, false);
    }

    /**
     * Fetches a script and compiles it, or uses the cached varient.
     *
     * @param path The path of the script.
     * @param useAbsPath Use path as-is; don't look under Scripts resources.
     * @return The compiled script.
     */
    public static CompiledScript getScript(String path, boolean useAbsPath) {
        // Check if the script is cached.
        var sc = ScriptLoader.tryGet(ScriptLoader.scriptsCache.get(path));
        if (sc.isPresent()) {
            return sc.get();
        }

        try {
            CompiledScript script;
            if (!useAbsPath && usesSignoraGroupScope(path)) {
                script = compileWithGroupModules(path, SIGNORA_REQUIRE, "");
            } else if (!useAbsPath && WIND_FIELD_GROUP_SCRIPTS.contains(path)) {
                script = compileWithGroupModules(path, WIND_FIELD_REQUIRE,
                        "local gadgets, suites, base_info = gadgets, suites, base_info\n");
            } else if (!useAbsPath && path.equals("Scene/3/scene3_group133001080.lua")) {
                script = compileWithGroupModules(path, SEA_LANTERN_PARKOUR_REQUIRE, "");
            } else if (!useAbsPath && usesDeathZoneModule(path)) {
                script = compileWithGroupModules(path, DEATH_ZONE_REQUIRE, "");
            } else if (Configuration.FAST_REQUIRE) {
                // Attempt to load the script.
                var scriptPath = useAbsPath ? Paths.get(path) : FileUtils.getScriptPath(path);
                if (!Files.exists(scriptPath)) {
                    Grasscutter.getLogger().debug("Could not find script at path {}", path);
                    return null;
                }

                // Compile the script from the file.
                var source = Files.newBufferedReader(scriptPath);
                script = ScriptLoader.getEngine().compile(source);
            } else {
                // Load the script sources.
                var sources = ScriptLoader.readScript(path, useAbsPath);
                if (sources == null) return null;

                // Check to see if the script references other scripts.
                if (sources.contains("require")) {
                    var lines = sources.split("\n");
                    var output = new StringBuilder();
                    for (var line : lines) {
                        // Skip non-require lines.
                        if (!line.startsWith("require")) {
                            output.append(line).append("\n");
                            continue;
                        }

                        // Extract the script name.
                        var scriptName = line.substring(9, line.length() - 1);
                        // Resolve the script path.
                        var scriptPath = "Common/" + scriptName + ".lua";
                        var scriptSource = ScriptLoader.readScript(scriptPath, useAbsPath);
                        if (scriptSource == null) continue;

                        // Append the script source.
                        output.append(scriptSource).append("\n");
                    }
                    sources = output.toString();
                }

                // Compile the script & cache it in memory.
                script = ScriptLoader.getEngine().compile(sources);
            }

            if (script != null) {
                ScriptLoader.scriptsCache.put(path, new SoftReference<>(script));
            }
            return script;
        } catch (Exception e) {
            Grasscutter.getLogger()
                    .error("Loading script {} failed! - {}", path, e.getLocalizedMessage());
            return null;
        }
    }

    public static SceneMeta getSceneMeta(int sceneId) {
        return tryGet(sceneMetaCache.get(sceneId))
                .orElseGet(
                        () -> {
                            var instance = SceneMeta.of(sceneId);
                            sceneMetaCache.put(sceneId, new SoftReference<>(instance));
                            return instance;
                        });
    }
}
