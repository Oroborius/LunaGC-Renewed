package emu.grasscutter.scripts.data;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.world.FrostbearingTree;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.scripts.ScriptLoader;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.script.*;
import lombok.*;
import org.luaj.vm2.*;

@ToString
@Setter
public final class SceneGroup {
    public transient int
            block_id; // Not an actual variable in the scripts but we will keep it here for reference

    public int id;
    public int refresh_id;
    public Position pos;

    public Map<Integer, SceneMonster> monsters; // <ConfigId, Monster>
    public Map<Integer, SceneNPC> npcs; // <ConfigId, Npc>
    public Map<Integer, SceneGadget> gadgets; // <ConfigId, Gadgets>
    public Map<String, SceneTrigger> triggers;
    public Map<Integer, SceneRegion> regions;
    public List<SceneSuite> suites;
    public List<SceneVar> variables;

    public SceneBusiness business;
    public SceneGarbage garbages;
    public SceneInitConfig init_config;
    @Getter public boolean dynamic_load = false;
    public boolean dontUnload = false;

    public SceneReplaceable is_replaceable;

    /* These are not script variables. */
    private transient boolean loaded;
    /**
     * Flow groups describe each suite completely, with the state of every gadget, and stay in the suite
     * they reached.
     */
    @Getter private transient boolean flow;

    private transient CompiledScript script;
    private transient Bindings bindings;
    public String overrideScriptPath;

    public static SceneGroup of(int groupId) {
        var group = new SceneGroup();
        group.id = groupId;
        return group;
    }

    public boolean isLoaded() {
        return this.loaded;
    }

    public void setLoaded(boolean loaded) {
        this.loaded = loaded;
    }

    public int getBusinessType() {
        return this.business == null ? 0 : this.business.type;
    }

    public List<SceneGadget> getGarbageGadgets() {
        return this.garbages == null ? null : this.garbages.gadgets;
    }

    public CompiledScript getScript() {
        return this.script;
    }

    public SceneSuite getSuiteByIndex(int index) {
        if (index < 1 || index > suites.size()) {
            return null;
        }
        return this.suites.get(index - 1);
    }

    public Bindings getBindings() {
        return this.bindings;
    }

    private void indexEncounterGadgets() {
        if (!(this.bindings.get("gadgets") instanceof LuaTable gadgetTable)) {
            return;
        }
        var byConfigId = new LuaTable();
        for (int i = 1; i <= gadgetTable.length(); i++) {
            var gadget = gadgetTable.get(i);
            if (gadget.istable() && gadget.get("config_id").isint()) {
                byConfigId.set(gadget.get("config_id"), gadget);
            }
        }
        var metatable = new LuaTable();
        metatable.set("__index", byConfigId);
        gadgetTable.setmetatable(metatable);
    }

    public synchronized SceneGroup load(int sceneId) {
        if (this.loaded) {
            return this;
        }
        // Set flag here so if there is no script, we don't call this function over and over again.
        this.setLoaded(true);
        // Create the bindings.
        this.bindings = ScriptLoader.getEngine().createBindings();

        String path = "Scene/%s/scene%s_group%s.lua".formatted(sceneId, sceneId, this.id);
        boolean useOverride = overrideScriptPath != null && !overrideScriptPath.isEmpty();
        var cs = useOverride ? ScriptLoader.getScript(overrideScriptPath, true) : ScriptLoader.getScript(path);

        if (cs == null) {
            return this;
        }

        this.script = cs;

        // Eval script
        try {
            try {
                ScriptLoader.eval(cs, this.bindings);
            } catch (ScriptException | LuaError e) {
                cs = useOverride ? null : ScriptLoader.getScriptWithoutModules(path);
                if (cs == null) throw e;
                Grasscutter.getLogger()
                        .debug("Group {} is loaded without its modules' use of local tables: {}", this.id, e.getMessage());
                this.script = cs;
                this.bindings = ScriptLoader.getEngine().createBindings();
                ScriptLoader.eval(cs, this.bindings);
            }
            if (!useOverride && ScriptLoader.usesSignoraGroupScope(path)) {
                indexEncounterGadgets();
            }

            // Set
            this.monsters =
                    ScriptLoader.getSerializer()
                            .toList(SceneMonster.class, this.bindings.get("monsters"))
                            .stream()
                            .collect(Collectors.toMap(x -> x.config_id, y -> y, (a, b) -> a));
            this.monsters.values().forEach(m -> m.group = this);

            this.npcs =
                    ScriptLoader.getSerializer().toList(SceneNPC.class, this.bindings.get("npcs")).stream()
                            .collect(Collectors.toMap(x -> x.config_id, y -> y, (a, b) -> a));
            this.npcs.values().forEach(m -> m.group = this);

            this.gadgets =
                    ScriptLoader.getSerializer()
                            .toList(SceneGadget.class, this.bindings.get("gadgets"))
                            .stream()
                            .collect(Collectors.toMap(x -> x.config_id, y -> y, (a, b) -> a));
            this.gadgets.values().forEach(m -> m.group = this);
            if (this.id == FrostbearingTree.ICE_GROUP) {
                // The orb is restored by the group-load trigger when the ice is already gone.
                var ice = this.gadgets.get(FrostbearingTree.ICE);
                if (ice != null) ice.setIsOneoff(true);
            }

            this.triggers =
                    ScriptLoader.getSerializer()
                            .toList(SceneTrigger.class, this.bindings.get("triggers"))
                            .stream()
                            .collect(Collectors.toMap(SceneTrigger::getName, y -> y, (a, b) -> a));
            this.triggers.values().forEach(t -> t.currentGroup = this);

            this.flow = this.bindings.get("suite_disk") instanceof LuaTable;
            this.suites =
                    this.flow
                            ? readFlowSuites((LuaTable) this.bindings.get("suite_disk"))
                            : ScriptLoader.getSerializer()
                                    .toList(SceneSuite.class, this.bindings.get("suites"));
            this.regions =
                    ScriptLoader.getSerializer()
                            .toList(SceneRegion.class, this.bindings.get("regions"))
                            .stream()
                            .collect(Collectors.toMap(x -> x.config_id, y -> y, (a, b) -> a));
            this.regions.values().forEach(m -> m.group = this);

            this.init_config =
                    ScriptLoader.getSerializer()
                            .toObject(SceneInitConfig.class, this.bindings.get("init_config"));

            // Garbages // TODO: fix properly later
            Object garbagesValue = this.bindings.get("garbages");
            if (garbagesValue instanceof LuaValue garbagesTable) {
                this.garbages = new SceneGarbage();
                if (garbagesTable.checktable().get("gadgets") != LuaValue.NIL) {
                    this.garbages.gadgets =
                            ScriptLoader.getSerializer()
                                    .toList(
                                            SceneGadget.class, garbagesTable.checktable().get("gadgets").checktable());
                    this.garbages.gadgets.forEach(m -> m.group = this);
                }
            }

            // Add variables to suite
            this.variables =
                    ScriptLoader.getSerializer().toList(SceneVar.class, this.bindings.get("variables"));

            // Add monsters and gadgets to suite
            this.suites.forEach(i -> i.init(this));
        } catch (ScriptException e) {
            Grasscutter.getLogger()
                    .error(
                            "An error occurred while loading group " + this.id + " in scene " + sceneId + ".", e);
        } catch (LuaError luaError) {
            Grasscutter.getLogger()
                    .error(
                            "An error occurred while loading group %s in scene %s.".formatted(this.id, sceneId),
                            luaError);
        }

        Grasscutter.getLogger().trace("Successfully loaded group {} in scene {}.", this.id, sceneId);
        return this;
    }

    private static List<SceneSuite> readFlowSuites(LuaTable disk) {
        var suites = new ArrayList<SceneSuite>();
        for (int i = 1; i <= disk.length(); i++) {
            var data = disk.get(i);
            var suite = new SceneSuite();
            suite.monsters = new ArrayList<>();
            suite.gadgets = new ArrayList<>();
            suite.triggers = new ArrayList<>();
            suite.regions = new ArrayList<>();
            suite.gadgetStates = new HashMap<>();
            suite.flowVariables = new HashMap<>();
            forEach(data, "monsters", m -> suite.monsters.add(m.get("config_id").toint()));
            forEach(
                    data,
                    "gadgets",
                    g -> {
                        suite.gadgets.add(g.get("config_id").toint());
                        suite.gadgetStates.put(g.get("config_id").toint(), g.get("state").toint());
                    });
            forEach(data, "triggers", t -> suite.triggers.add(t.tojstring()));
            forEach(data, "regions", r -> suite.regions.add(r.toint()));
            forEach(
                    data,
                    "variables",
                    v -> suite.flowVariables.put(v.get("name").tojstring(), v.get("value").toint()));
            suites.add(suite);
        }
        return suites;
    }

    private static void forEach(LuaValue data, String list, Consumer<LuaValue> action) {
        if (!data.istable() || !data.get(list).istable()) return;
        var table = data.get(list);
        for (int i = 1; i <= table.length(); i++) action.accept(table.get(i));
    }

    public int findInitSuiteIndex(int exclude_index) { // TODO: Investigate end index
        if (init_config == null) return 1;
        if (init_config.io_type == 1) return init_config.suite; // IO TYPE FLOW
        if (init_config.rand_suite) {
            if (suites.size() == 1) {
                return init_config.suite;
            } else {
                List<Integer> randSuiteList = new ArrayList<>();
                for (int i = 0; i < suites.size(); i++) {
                    if (i == exclude_index) continue;

                    var suite = suites.get(i);
                    for (int j = 0; j < suite.rand_weight; j++) randSuiteList.add(i);
                }

                return randSuiteList.get(new Random().nextInt(randSuiteList.size()));
            }
        }
        return init_config.suite;
    }

    public Optional<SceneBossChest> searchBossChestInGroup() {
		if (this.gadgets == null || this.gadgets.isEmpty()) {
			return Optional.empty();
		}

		return this.gadgets.values().stream()
				.filter(g -> g.boss_chest != null && g.boss_chest.monster_config_id > 0)
				.map(g -> g.boss_chest)
				.findFirst();
	}
}
