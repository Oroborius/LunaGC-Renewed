-- The gliding exam advances the active plot step when its challenge ends.
function exam_success(context, evt)
    ScriptLib.SetGroupVariableValue(context, "started", 0)
    return ScriptLib.FinishGlidingExam(context, 48002, true)
end

function exam_failure(context, evt)
    ScriptLib.SetGroupVariableValue(context, "started", 0)
    return ScriptLib.FinishGlidingExam(context, 48002, false)
end
