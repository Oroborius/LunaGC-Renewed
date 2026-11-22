package emu.grasscutter.scripts.data.controller;

import emu.grasscutter.*;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.game.props.ElementType;
import emu.grasscutter.scripts.*;
import emu.grasscutter.scripts.data.SceneGroup;
import java.util.Set;
import javax.script.*;
import org.luaj.vm2.*;

public class EntityController {
    private static final Set<String> SERVER_CALLED = Set.of("OnBeHurt", "OnDie", "OnTimer");

    private transient CompiledScript entityController;
    private transient Bindings entityControllerBindings;

    public EntityController(CompiledScript entityController, Bindings entityControllerBindings) {
        this.entityController = entityController;
        this.entityControllerBindings = entityControllerBindings;
    }

    public void onBeHurt(GameEntity entity, ElementType elementType, boolean isHost) {
        callControllerScriptFunc(
                entity,
                "OnBeHurt",
                LuaValue.valueOf(elementType.getValue()),
                LuaValue.valueOf(0),
                LuaValue.valueOf(isHost));
    }

    public void onDie(GameEntity entity, ElementType elementType) {
        callControllerScriptFunc(
                entity, "OnDie", LuaValue.valueOf(elementType.getValue()), LuaValue.valueOf(0));
    }

    public void onTimer(GameEntity entity, int now) {
        callControllerScriptFunc(entity, "OnTimer", LuaValue.valueOf(now));
    }

    public int onClientExecuteRequest(GameEntity entity, int param1, int param2, int param3) {
        if (DebugConstants.LOG_LUA_SCRIPTS) {
            Grasscutter.getLogger()
                    .debug(
                            "Request on {}, {}: {}",
                            entity.getGroupId(),
                            param1,
                            entity.getPosition().toString());
        }
        LuaValue value =
                callControllerScriptFunc(
                        entity,
                        "OnClientExecuteReq",
                        LuaValue.valueOf(param1),
                        LuaValue.valueOf(param2),
                        LuaValue.valueOf(param3));
        if (value.isint() && value.toint() == 1) return 1;

        return 0;
    }

    // TODO actual execution should probably be handle by EntityControllerScriptManager
    private LuaValue callControllerScriptFunc(GameEntity entity, String funcName, LuaValue arg1) {
        return callControllerScriptFunc(entity, funcName, arg1, LuaValue.NIL, LuaValue.NIL);
    }

    private LuaValue callControllerScriptFunc(
            GameEntity entity, String funcName, LuaValue arg1, LuaValue arg2) {
        return callControllerScriptFunc(entity, funcName, arg1, arg2, LuaValue.NIL);
    }

    private LuaValue callControllerScriptFunc(
            GameEntity entity, String funcName, LuaValue arg1, LuaValue arg2, LuaValue arg3) {
        LuaValue funcLua = null;
        if (funcName != null && !funcName.isEmpty()) {
            funcLua = (LuaValue) entityControllerBindings.get(funcName);
        }

        LuaValue ret = LuaValue.ONE;

        if (funcLua != null) {
            // SB-01: controller scripts used to run with only the current entity set, so every
            // ScriptLib call that needs the scene script manager or the current group
            // (KillEntityByConfigId, SetGadgetStateByConfigId, group variables, ...) failed with an
            // NPE. Give them the gadget's own scene/group context, the same way group triggers get
            // it in SceneScriptManager.realCallEvent/handleEventForTrigger. A controller can run
            // nested inside a group trigger (trigger -> KillEntityByConfigId -> onDie -> OnDie), so
            // the previous thread-local values are restored afterwards instead of being removed.
            var scriptLib = ScriptLoader.getScriptLib();
            var prevManager = scriptLib.getSceneScriptManager();
            var prevGroup = scriptLib.getCurrentGroup().orElse(null);
            var prevEntity = scriptLib.getCurrentEntity().orElse(null);
            try {
                var scene = entity.getScene();
                var scriptManager = scene != null ? scene.getScriptManager() : null;
                if (scriptManager != null) {
                    scriptLib.setSceneScriptManager(scriptManager);
                    // Side-effect-free lookup (no block loading / group registration): this runs on
                    // every OnTimer tick. A gadget without a registered group keeps no group.
                    SceneGroup group = null;
                    if (entity.getGroupId() > 0) {
                        var groupInstance = scriptManager.getGroupInstanceById(entity.getGroupId());
                        if (groupInstance != null) group = groupInstance.getLuaGroup();
                    }
                    if (group != null) scriptLib.setCurrentGroup(group);
                    // Lookup failed: keep a caller's group from the same scene (old behaviour when
                    // nested in a trigger), but never a group from another scene.
                    else if (prevManager != scriptManager) scriptLib.removeCurrentGroup();
                } else {
                    // No scene: don't let the script act on a stale context from an earlier call.
                    scriptLib.removeSceneScriptManager();
                    scriptLib.removeCurrentGroup();
                }
                scriptLib.setCurrentEntity(entity);
                ret =
                        funcLua
                                .invoke(new LuaValue[] {ScriptLoader.getScriptLibLua(), arg1, arg2, arg3})
                                .arg1();
            } catch (LuaError error) {
                ScriptLib.logger.error(
                        "[LUA] call function failed in gadget {} with {} {} {},{}",
                        entity.getEntityTypeId(),
                        funcName,
                        arg1,
                        arg2,
                        arg3,
                        error);
                ret = LuaValue.valueOf(-1);
            } finally {
                // SB-01: restore the caller's context (see above).
                scriptLib.restoreContext(prevManager, prevGroup, prevEntity);
            }
        } else if (funcName != null && !SERVER_CALLED.contains(funcName)) {
            ScriptLib.logger.error(
                    "[LUA] unknown func in gadget {} with {} {} {} {}",
                    entity.getEntityTypeId(),
                    funcName,
                    arg1,
                    arg2,
                    arg3);
        }
        return ret;
    }
}
