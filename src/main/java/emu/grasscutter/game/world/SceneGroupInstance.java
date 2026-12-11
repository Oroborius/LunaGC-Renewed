package emu.grasscutter.game.world;

import dev.morphia.annotations.*;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.scripts.data.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import lombok.*;
import org.bson.types.ObjectId;

// Looked up by (owner, group) every time a group loads; the owner index alone reads every group the
// owner ever visited.
@Indexes(@Index(fields = {@Field("ownerUid"), @Field("groupId")}))
@Entity(value = "group_instances", useDiscriminator = false)
public final class SceneGroupInstance {
    @Id private ObjectId id;

    @Indexed private int ownerUid; // This group is owned by the host player
    @Getter private int groupId;

    @Getter private transient SceneGroup luaGroup;
    /** nanoTime of the last script RefreshGroup; breaks GADGET_CREATE -> RefreshGroup loops (#61, #86). */
    @Getter @Setter private transient long lastScriptRefreshNanos;
    @Getter @Setter private int targetSuiteId;
    @Getter @Setter private int activeSuiteId;
    @Getter private Set<Integer> deadEntities; // Config_ids
    private boolean isCached;

    @Getter private Map<Integer, Integer> cachedGadgetStates;
    @Getter private Map<String, Integer> cachedVariables;

    @Getter @Setter private int lastTimeRefreshed;

    /** Flow groups: suites that were added to the active one. */
    @Getter private Set<Integer> extraSuites = new HashSet<>();

    /** Flow groups: the active suite was chosen for the next time the group loads. */
    @Getter @Setter private boolean suitePending;

    /**
     * Config ids of persistent gadgets that a script added on top of the suite and that are still
     * there. They come back with the group.
     */
    @Getter private Set<Integer> scriptGadgets = new HashSet<>();

    /** A script ended this group: it stays until it unloads and never comes back. */
    @Getter @Setter private boolean ended;

    public SceneGroupInstance(SceneGroup group, Player owner) {
        this.luaGroup = group;
        this.groupId = group.id;
        this.targetSuiteId = 0;
        this.activeSuiteId = 0;
        this.lastTimeRefreshed = 0;
        this.ownerUid = owner.getUid();
        this.deadEntities = new HashSet<>();
        this.cachedGadgetStates = new ConcurrentHashMap<>();
        this.cachedVariables = new ConcurrentHashMap<>();

        this.isCached =
                false; // This is true when the group is not loaded on scene but caches suite data
    }

    @Deprecated // Morphia only!
    SceneGroupInstance() {
        this.cachedVariables = new ConcurrentHashMap<>();
        this.deadEntities = new HashSet<>();
        this.cachedGadgetStates = new ConcurrentHashMap<>();
    }

    public void setLuaGroup(SceneGroup group) {
        this.luaGroup = group;
        this.groupId = group.id;
    }

    public boolean isCached() {
        return this.isCached;
    }

    public void setCached(boolean value) {
        this.isCached = value;
        save(); // Save each time a group is registered or unregistered
    }

    public void cacheGadgetState(SceneGadget g, int state) {
        boolean opened = state == emu.grasscutter.scripts.constants.ScriptGadgetState.ChestOpened;
        boolean flow = g.group != null && g.group.isFlow();
        if (!g.persistent && !opened && !flow) {
            return; // Only persistent gadgets, flow groups, and chests once opened
        }
        var old = cachedGadgetStates.put(g.config_id, state);
        // An opened chest stays opened: write it now rather than only when the group unloads,
        // which a relog or a crash can skip.
        if (opened && (old == null || old != state)) save();
    }

    public int getCachedGadgetState(SceneGadget g) {
        Integer state = cachedGadgetStates.getOrDefault(g.config_id, null);
        return (state == null) ? g.state : state;
    }

    /** Adds the progress of a second saved copy of this group. */
    public void merge(SceneGroupInstance other) {
        this.deadEntities.addAll(other.deadEntities);
        this.scriptGadgets.addAll(other.scriptGadgets);
        other.cachedGadgetStates.forEach(
                (id, state) -> {
                    if (state == emu.grasscutter.scripts.constants.ScriptGadgetState.ChestOpened) {
                        this.cachedGadgetStates.put(id, state);
                    } else {
                        this.cachedGadgetStates.putIfAbsent(id, state);
                    }
                });
        other.cachedVariables.forEach(this.cachedVariables::putIfAbsent);
    }

    /** Takes over how far the puzzle of this group is in another world. */
    public void copyPuzzle(SceneGroupInstance other) {
        this.activeSuiteId = other.activeSuiteId;
        this.targetSuiteId = 0;
        this.suitePending = other.suitePending;
        this.ended = other.ended;
        this.extraSuites = new HashSet<>(other.extraSuites);
        this.scriptGadgets = new HashSet<>(other.scriptGadgets);
        this.cachedVariables.putAll(other.cachedVariables);
        // What was looted is tracked for each player.
        other.cachedGadgetStates.forEach(
                (id, state) -> {
                    if (state != emu.grasscutter.scripts.constants.ScriptGadgetState.ChestOpened) {
                        this.cachedGadgetStates.merge(
                                id,
                                state,
                                (mine, theirs) ->
                                        mine == emu.grasscutter.scripts.constants.ScriptGadgetState.ChestOpened
                                                ? mine
                                                : theirs);
                    }
                });
        for (int id : other.deadEntities) {
            var gadget = this.luaGroup.gadgets.get(id);
            if (gadget == null || !gadget.isOneoff) this.deadEntities.add(id);
        }
    }

    /** Forgets the progress in this group, but not which chests were opened or things picked up. */
    public void forgetFlowState() {
        this.cachedGadgetStates
                .values()
                .removeIf(
                        state -> state != emu.grasscutter.scripts.constants.ScriptGadgetState.ChestOpened);
        this.deadEntities.removeIf(
                id -> {
                    var gadget = this.luaGroup.gadgets.get(id);
                    return gadget == null || !gadget.isOneoff;
                });
    }

    /** Forgets all progress in this group. */
    public void reset() {
        this.extraSuites.clear();
        this.scriptGadgets.clear();
        this.suitePending = false;
        this.ended = false;
        this.targetSuiteId = 0;
        this.activeSuiteId = 0;
        this.deadEntities.clear();
        this.cachedGadgetStates.clear();
        this.cachedVariables.clear();
        this.luaGroup.variables.forEach(v -> this.cachedVariables.put(v.name, v.value));
    }

    public void save() {
        DatabaseHelper.saveGroupInstance(this);
    }
}
