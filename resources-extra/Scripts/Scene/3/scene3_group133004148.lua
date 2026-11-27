-- The gliding exam advances the active plot step when its challenge ends.
function exam_success(context, evt)
    ScriptLib.SetGroupVariableValue(context, "started", 0)
    for suite = 2, 14 do ScriptLib.RemoveExtraGroupSuite(context, 133004148, suite) end
    ScriptLib.AddExtraGroupSuite(context, 133004148, 15)
    ScriptLib.SetGroupVariableValue(context, "transition", 1)
    return ScriptLib.FinishGlidingExam(context, 42702, true)
end

function exam_failure(context, evt)
    ScriptLib.SetGroupVariableValue(context, "started", 0)
    return ScriptLib.FinishGlidingExam(context, 42702, false)
end
