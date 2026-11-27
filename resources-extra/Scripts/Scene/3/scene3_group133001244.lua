-- The gliding exam advances the active plot step when its challenge ends.
-- Both endings clear the course and checkpoint suites, so a retry starts from a clean course.
local function clear_exam_course(context)
    for suite = 2, 8 do
        ScriptLib.RemoveExtraGroupSuite(context, GROUP, suite)
    end
    ScriptLib.SetGroupVariableValue(context, "started", 0)
    ScriptLib.SetGroupVariableValue(context, "step", 0)
end
function exam_success(context, evt)
    clear_exam_course(context)
    return ScriptLib.FinishGlidingExam(context, 48002, true)
end
function exam_failure(context, evt)
    clear_exam_course(context)
    return ScriptLib.FinishGlidingExam(context, 48002, false)
end
