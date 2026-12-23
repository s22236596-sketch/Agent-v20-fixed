package com.test.agent.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Deterministic workflow skeleton for small local models. The LLM chooses the
 * concrete commands and file contents, while this class constrains the order
 * of work and the evidence required before delivery.
 */
public final class WorkflowPlan {
    public static final class Plan {
        public final GoalResolver.Kind kind;
        public final List<String> stages;
        public final List<String> gates;

        private Plan(GoalResolver.Kind kind, List<String> stages, List<String> gates) {
            this.kind = kind;
            this.stages = Collections.unmodifiableList(new ArrayList<>(stages));
            this.gates = Collections.unmodifiableList(new ArrayList<>(gates));
        }

        public String promptText() {
            StringBuilder out = new StringBuilder("Deterministic workflow for this task:\n");
            for (int i = 0; i < stages.size(); i++) {
                out.append(i + 1).append(". ").append(stages.get(i)).append('\n');
            }
            out.append("Completion gates (must be satisfied or explicitly reported as blocked):\n");
            for (String gate : gates) out.append("- ").append(gate).append('\n');
            out.append("\nExecution policy:\n");
            out.append("- At every turn, choose the earliest stage that is not yet supported by tool evidence; perform that next action instead of restating the whole plan.\n");
            out.append("- One dependent action at a time. After a tool returns, inspect its output/exit code and update the next step.\n");
            out.append("- Do not repeat a completed stage unless new evidence shows it failed or became stale.\n");
            out.append("- For missing dependencies: inspect first, identify the exact required package/tool, install only that missing item, then re-check availability.\n");
            out.append("- For long commands, use a supervised background job and wait for a final exit code; logs alone are not success.\n");
            out.append("Do not skip discovery, do not install unrelated dependencies, and do not claim a stage is complete without tool evidence.");
            return out.toString();
        }
    }

    private WorkflowPlan() { }

    public static Plan forTask(GoalResolver.Resolution resolution) {
        List<String> stages = new ArrayList<>();
        List<String> gates = new ArrayList<>();
        switch (resolution.kind) {
            case ANDROID_APP:
                Collections.addAll(stages,
                        "Understand the latest requested features and final APK deliverable.",
                        "Read-only phone/toolchain preflight; inspect the workspace and existing project before writing.",
                        "Choose build profile: preserve Gradle/Kotlin projects; use the lightweight Java builder only for a new dependency-free Java app.",
                        "Prepare only missing dependencies that this selected profile actually needs.",
                        "Create or update the complete project in a dedicated directory; include source, manifest, resources and build notes.",
                        "Build the APK; use a supervised background job for long builds and poll until an exit code is recorded.",
                        "Run independent APK structure, package/launcher, alignment and signature verification.",
                        "Deliver exact source and APK paths with separate build and verification results.");
                Collections.addAll(gates,
                        "A connected phone_status preflight must precede any install/download.",
                        "An existing Gradle/Kotlin/Compose project must never be passed to the lightweight Java-only builder.",
                        "An APK is not complete until a real file exists, the build exit code is zero, and verification results are known.",
                        "If Full Control is disabled, continue safe source work where possible and report the blocked build stage; do not falsely claim that no work can be done.");
                break;
            case ANDROID_BUILD:
                Collections.addAll(stages,
                        "Inspect the existing Android project and identify its current build system.",
                        "Check available JDK, Gradle wrapper, Android SDK and required build tools.",
                        "Preserve project configuration and resolve only missing dependencies.",
                        "Build the requested variant and inspect complete logs/exit status.",
                        "Verify the exact output APK and deliver its path.");
                Collections.addAll(gates,
                        "Use the existing Gradle wrapper when present; do not replace it with a manual Java builder.",
                        "A zero exit code and verified output APK are required for a success claim.");
                break;
            case PYTHON_PROJECT:
                Collections.addAll(stages,
                        "Resolve expected behavior and output format.",
                        "Inspect target directory and existing files.",
                        "Create a runnable Python project using the standard library unless a real dependency is required.",
                        "Run syntax/runtime checks and focused tests when the environment allows.",
                        "Deliver exact paths and test results.");
                gates.add("Do not install a package when standard-library functionality is sufficient.");
                break;
            case BLENDER_3D:
                Collections.addAll(stages,
                        "Check whether Blender and the authenticated local bridge are available.",
                        "Inspect current scene and decide whether to create a new scene or modify an existing one.",
                        "Create geometry/materials/lighting/camera with a bounded Blender Python script.",
                        "Save the .blend and any requested exports, then verify that the files exist.",
                        "Deliver exact output paths and bridge/script result.");
                gates.add("Do not download or install Blender unless the task requires it and the user-approved environment lacks it.");
                break;
            case GIT_PROJECT:
                Collections.addAll(stages,
                        "Resolve the exact repository/source and intended destination.",
                        "Inspect repository identity, default branch, README, license and build instructions before execution.",
                        "Clone only the requested/necessary repository and pin the selected commit.",
                        "Install only documented, missing dependencies and build/test as appropriate.",
                        "Deliver the checked-out path, revision and verified result.");
                gates.add("Never clone an unrelated repository just to obtain an example or satisfy a generic app request.");
                break;
            case TERMUX_TASK:
                Collections.addAll(stages,
                        "Discover Termux state, permissions, relevant files and installed commands.",
                        "Plan the smallest safe operation and dependencies.",
                        "Execute under the current Termux user's permissions.",
                        "Check process exit status, resulting files and logs.",
                        "Report exact paths and any remaining blocker.");
                gates.add("Do not claim root access; ask before destructive changes or broad configuration edits.");
                break;
            case CODE_ARTIFACT:
                Collections.addAll(stages,
                        "Resolve the requested artifact and language from context.",
                        "Inspect the target directory and any existing file before editing.",
                        "Create complete source files with a minimal dependency set.",
                        "Run a relevant syntax check or example when possible.",
                        "Deliver exact source path and validation result.");
                gates.add("Do not overwrite an existing file without inspecting it and setting explicit overwrite intent.");
                break;
            default:
                stages.add("Answer the user's question directly; do not execute development tools without an explicit task.");
                gates.add("Conversational requests must not inherit stale project intent.");
                break;
        }
        return new Plan(resolution.kind, stages, gates);
    }
}
