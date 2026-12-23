package com.test.agent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Deterministic intent/context layer for local models. It attaches explicit
 * refinements to an active project without letting unrelated short questions
 * inherit stale project intent.
 */
public final class GoalResolver {
    public enum Kind { CHAT, CODE_ARTIFACT, ANDROID_APP, ANDROID_BUILD, TERMUX_TASK, GIT_PROJECT, BLENDER_3D, PYTHON_PROJECT }

    public static final class Resolution {
        public final Kind kind;
        public final String goal;
        public final String currentInstruction;
        public final String stack;
        public final String deliverable;
        public final boolean executionRequired;
        public final boolean continuation;
        public final boolean ambiguous;

        Resolution(Kind kind, String goal, String currentInstruction, String stack, String deliverable,
                   boolean executionRequired, boolean continuation, boolean ambiguous) {
            this.kind = kind;
            this.goal = goal;
            this.currentInstruction = currentInstruction;
            this.stack = stack;
            this.deliverable = deliverable;
            this.executionRequired = executionRequired;
            this.continuation = continuation;
            this.ambiguous = ambiguous;
        }

        public String promptContext() {
            StringBuilder out = new StringBuilder();
            out.append("Resolved task type: ").append(kind).append('\n');
            out.append("Resolved project goal: ").append(goal).append('\n');
            out.append("Latest user instruction: ").append(currentInstruction).append('\n');
            out.append("Implementation profile: ").append(stack).append('\n');
            out.append("Expected deliverable: ").append(deliverable).append('\n');
            out.append("Continuation of an active task: ").append(continuation ? "yes" : "no").append('\n');
            out.append("Execution requested: ").append(executionRequired ? "yes" : "no");
            return out.toString();
        }
    }

    private static final Pattern EXECUTE = Pattern.compile(
            "(?i)\\b(banao|bana\\s*(?:ke|kar)\\s*(?:do|dena)|bana\\s*do|ban\\s*do|likho|likh\\s*(?:ke|kar)\\s*(?:do|dena)|likh\\s*do|create|make|build|compile|run|execute|test|install|download|clone|generate|export|render|save|fix|repair|update|edit|start|chalao|karo|kar\\s*do|bana\\s*na|bana(?:na|ni|ne)(?:\\s+hai)?|banwani(?:\\s+hai)?|provide\\s*karo|de\\s*do)\\b");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "(?i)^(isko|ise|usko|usi|same|continue|next|phir|bas|sirf|kotlin|java|termux|android|mobile|phone|build|ui|ux|animation|design|offline|online|repo|github|blender|python|haan|ha|yes|ok|theek|ab\\s+(?:isko|ise|usme|isme|aage|continue|next|same|ye))\\b.*");
    private static final Pattern ANDROID = Pattern.compile("(?i)\\b(android|apk|mobile\\s+app(?:lication)?|android\\s+app(?:lication)?|phone\\s+app)\\b");
    private static final Pattern MOBILE_TARGET = Pattern.compile("(?i)\\b(?:phone|mobile)\\s+(?:ke\\s+liye|par|mein)|\\bfor\\s+(?:my\\s+)?phone\\b");
    // Common app/product nouns let the agent infer an Android app from a natural
    // creation request even when the user never says APK, Android, or build.
    private static final String APP_NOUNS = "(?:app|application|calculator|stopwatch|timer|todo(?:\\s+list)?|task\\s+manager|notes?\\s+app|expense\\s+tracker|budget\\s+tracker|school\\s+management(?:\\s+system)?|inventory(?:\\s+(?:manager|tracker))?|music(?:\\s+(?:player|streaming))?|video(?:\\s+(?:player|streaming))?|file\\s+manager|qr\\s+scanner|alarm(?:\\s+clock)?|weather(?:\\s+app)?|camera(?:\\s+app)?|chat(?:bot)?(?:\\s+app)?|AI(?:\\s+(?:chatbot|assistant))?|messaging(?:\\s+app)?|banking(?:\\s+app)?|social\\s+media(?:\\s+app)?|browser|flashlight|unit\\s+converter|currency\\s+converter|attendance(?:\\s+app)?|shopping(?:\\s+app)?|recipe(?:\\s+app)?|habit(?:\\s+tracker|\\s+app)?|fitness\\s+tracker|fitness(?:\\s+app)?|music|video|camera|shopping|notes|reminder|calendar|dictionary|translator|password\\s+manager|invoice\\s+maker|billing\\s+app|point\\s+of\\s+sale|pos\\s+app|quiz(?:\\s+app)?|learning(?:\\s+app)?|education(?:\\s+app)?|photo\\s+editor|video\\s+editor|image\\s+editor|drawing\\s+app|paint\\s+app|document\\s+scanner|pdf\\s+(?:reader|editor)|ebook\\s+reader|audio\\s+player|voice\\s+recorder|screen\\s+recorder|password\\s+generator|qr\\s+(?:code\\s+)?generator|barcode\\s+scanner|pomodoro\\s+timer|flashcard\\s+app|project\\s+management(?:\\s+app)?|customer\\s+management|expense\\s+manager|canteen\\s+app|restaurant\\s+app|delivery\\s+app|booking\\s+app|ecommerce\\s+app|store\\s+app|portfolio\\s+app|simple\\s+game|game)";
    private static final Pattern APP_NOUN = Pattern.compile("(?i)\\b" + APP_NOUNS + "\\b");
    // A named product followed by "app" is an unambiguous app request even
    // when the user omits verbs such as build/create/APK.
    private static final Pattern EXPLICIT_PRODUCT_APP = Pattern.compile("(?i)\\b(?:" + APP_NOUNS + ")\\s+app(?:lication)?\\b");
    private static final Pattern BLENDER = Pattern.compile("(?i)\\b(blender|\\.blend|3d\\s+(model|scene|house|object)|low.poly)\\b");
    private static final Pattern BLENDER_DELIVERABLE = Pattern.compile(
            "(?i)(?:\\bblender\\b.*\\b(3d\\s+)?(house|ghar|room|kamra|scene|model|object|character|environment|asset|vehicle|car|low[ -]?poly)\\b"
                    + "|\\b(3d\\s+)?(house|ghar|room|kamra|scene|model|object|character|environment|asset|vehicle|car|low[ -]?poly)\\b.*\\bblender\\b"
                    + "|\\b(low[ -]?poly)\\s+(house|ghar|room|kamra|scene|model|object|character|environment|asset)\\b)");
    private static final Pattern PYTHON = Pattern.compile("(?i)\\b(python\\s+(script|project|program|file|code|me|mein)|\\.py\\b)\\b");
    private static final Pattern CODE = Pattern.compile("(?i)\\b(code|script|program|project|function|class|source\\s+file|website|web\\s+app|web\\s+page|webpage|html|css|javascript|\\bjs\\b|react|vue|node\\.js|game)\\b");
    private static final String APP_ACTIONS = "(?:banao|bana\\s*(?:ke|kar)\\s*(?:do|dena)|bana\\s*do|ban\\s*do|create|make|build|likho|likh\\s*(?:ke|kar)\\s*(?:do|dena)|bana\\s*na|bana(?:na|ni|ne)(?:\\s+hai)?|banwani(?:\\s+hai)?|develop|design\\s+and\\s+make)";
    private static final Pattern APP_CREATE = Pattern.compile("(?i)\\b" + APP_NOUNS + "\\b.*\\b" + APP_ACTIONS + "\\b|\\b" + APP_ACTIONS + "\\b.*\\b" + APP_NOUNS + "\\b");
    private static final Pattern PROJECT_REFINE = Pattern.compile(
            "(?i)\\b(kotlin|java|termux|android|mobile|phone|apk|gradle|ui|ux|animation|design|offline|online|github|repo|blender|python|android\\s+studio|dark\\s+mode|theme|history|database|button|screen|feature|sound|login|api|responsive)\\b.*\\b(kar[o]?|likho|banao|bana\\s*do|build|use|rakh[o]?|add|include|dena)\\b|\\b(isko|ise|usme|isme|usi|same)\\b.*\\b(kar[o]?|likho|banao|bana\\s*do|build|update|fix|add|include)\\b");

    private GoalResolver() { }

    public static Resolution resolve(String current, String savedGoal, String savedKind, List<String> recentUserMessages) {
        String message = clean(current);
        String active = clean(savedGoal);
        List<String> recent = recentUserMessages == null ? new ArrayList<String>() : recentUserMessages;
        boolean hasActive = !active.isEmpty();

        // A new explicit topic must not be classified by stale chat history.
        boolean conversationalQuestion = isClearlyConversational(message);
        boolean independent = startsNewIndependentGoal(message) || conversationalQuestion;
        String previousUserTurn = previousUserTurn(recent, message);
        boolean interruptedByUnrelatedChat = hasActive && !previousUserTurn.isEmpty()
                && isClearlyConversational(previousUserTurn);
        boolean sameGoalReference = hasActive && refersToActiveGoalNoun(message, active)
                && !interruptedByUnrelatedChat;
        // A lone "APK" does not identify whether the user wants to create,
        // inspect or install one; do not inherit an old app goal from that noun.
        boolean standaloneApk = message.equalsIgnoreCase("apk");
        boolean shortFollowUp = !standaloneApk && message.length() <= 110 && (FOLLOW_UP.matcher(message).matches()
                || isConstraintOnly(message) || PROJECT_REFINE.matcher(message).find() || sameGoalReference);
        boolean explicitContinuation = Pattern.compile("(?i)^(isko|ise|usko|usme|isme|usi|same|continue|next|phir)\\b.*")
                .matcher(message).matches();
        boolean continuation = hasActive && shortFollowUp && !independent
                && (!interruptedByUnrelatedChat || explicitContinuation);
        String goal = continuation ? active : message;
        String semanticText = (continuation ? active + " " : "") + " " + message;
        String semantic = semanticText.toLowerCase(Locale.ROOT);
        Kind kind = (conversationalQuestion || standaloneApk) ? Kind.CHAT : classify(semantic, savedKind, continuation);
        String stack = detectStack(semantic, kind);
        boolean directExecution = !conversationalQuestion && EXECUTE.matcher(message).find();
        boolean inheritsExecution = continuation && kind != Kind.CHAT;
        boolean execution = !conversationalQuestion && kind != Kind.CHAT && (directExecution || inheritsExecution
                || isDirectBuildGoal(message, kind));
        // A lone product noun ("calculator", "stopwatch") is ambiguous even when an
        // older project mentioned it; never let stale history silently trigger work.
        boolean ambiguous = !execution && kind == Kind.CHAT && hasBareCreationNoun(message)
                && !EXPLICIT_PRODUCT_APP.matcher(message).find();

        String deliverable;
        switch (kind) {
            case ANDROID_APP:
                deliverable = "Complete native Android project source and a signed debug APK; inspect the phone toolchain, then build and verify after source is ready.";
                break;
            case ANDROID_BUILD:
                deliverable = "Build output APK plus build logs and independent APK verification; preserve the existing project's build system.";
                break;
            case BLENDER_3D:
                deliverable = "A saved Blender scene or exported 3D asset, with exact file path and validation result.";
                break;
            case PYTHON_PROJECT:
                deliverable = "Runnable Python source file or project, with execution output and tests when relevant.";
                break;
            case GIT_PROJECT:
                deliverable = "Only the user-requested or genuinely required repository, with inspected source/license, pinned revision and verified build output.";
                break;
            case TERMUX_TASK:
                deliverable = "Requested Termux operation completed with process exit status and exact paths.";
                break;
            case CODE_ARTIFACT:
                deliverable = "Requested source files; run or test them when requested or required by the task.";
                break;
            default:
                deliverable = "A direct conversational answer; do not execute tools without an explicit task.";
        }
        if (ambiguous) deliverable = "Ask one concise question to distinguish a calculation/query from creating an app/project.";
        return new Resolution(kind, goal, message, stack, deliverable, execution && !ambiguous,
                continuation, ambiguous);
    }

    private static Kind classify(String text, String savedKind, boolean continuation) {
        if (BLENDER.matcher(text).find()) return Kind.BLENDER_3D;
        if (PYTHON.matcher(text).find()) return Kind.PYTHON_PROJECT;
        if (ANDROID.matcher(text).find() || APP_CREATE.matcher(text).find()
                || EXPLICIT_PRODUCT_APP.matcher(text).find()
                || MOBILE_TARGET.matcher(text).find() && APP_NOUN.matcher(text).find()) {
            if (contains(text, "existing project") || contains(text, "mere project") || contains(text, "project ka apk")
                    || contains(text, "apk build") || contains(text, "build apk")) return Kind.ANDROID_BUILD;
            return Kind.ANDROID_APP;
        }
        if (contains(text, "github") || contains(text, "git clone") || contains(text, "repository") || contains(text, "repo")) return Kind.GIT_PROJECT;
        if (CODE.matcher(text).find()) return Kind.CODE_ARTIFACT;
        if (contains(text, "termux") || contains(text, "shell command") || contains(text, "pkg install")) return Kind.TERMUX_TASK;
        if (continuation && savedKind != null) {
            try { return Kind.valueOf(savedKind); } catch (Exception ignored) { }
        }
        return Kind.CHAT;
    }

    private static String detectStack(String text, Kind kind) {
        if (contains(text, "kotlin")) return "Kotlin + Gradle Android project";
        if (contains(text, "java")) return "Java Android project";
        if (kind == Kind.ANDROID_APP || kind == Kind.ANDROID_BUILD) return "Inspect current project first; default to lightweight native Java only for a new dependency-free app. Use Gradle when Kotlin, AndroidX, plugins or external dependencies are required.";
        if (kind == Kind.BLENDER_3D) return "Blender Python API, only through an authenticated running Blender bridge";
        if (kind == Kind.PYTHON_PROJECT) return "Python; prefer standard library unless a dependency is genuinely necessary";
        if (kind == Kind.GIT_PROJECT) return "Inspect named repository, preserve its build system, pin revision and avoid destructive overwrites";
        if (kind == Kind.TERMUX_TASK) return "Native Termux tools; install only missing task-required packages";
        return "Use the smallest compatible stack; do not add unrelated tools";
    }

    private static boolean isDirectBuildGoal(String message, Kind kind) {
        if (kind == Kind.ANDROID_APP && EXPLICIT_PRODUCT_APP.matcher(message).find()) return true;
        if (kind == Kind.ANDROID_APP && (ANDROID.matcher(message).find() || MOBILE_TARGET.matcher(message).find())
                && APP_NOUN.matcher(message).find()) return true;
        if (kind == Kind.ANDROID_BUILD && (contains(message, "apk") || contains(message, "build"))) return true;
        if (kind == Kind.BLENDER_3D && BLENDER_DELIVERABLE.matcher(message).find()) return true;
        if (kind == Kind.ANDROID_APP && message.matches("(?i)^(?:android|mobile)\\s+app$") ) return true;
        return false;
    }

    private static boolean startsNewIndependentGoal(String message) {
        String m = message.toLowerCase(Locale.ROOT);
        if (m.matches("(?s).*(naya project|new project|dusra project|another project|instead|ab ek naya|new app|naya app|nayi app).*")) return true;
        boolean creation = EXECUTE.matcher(m).find();
        if (creation && (BLENDER.matcher(m).find() || PYTHON.matcher(m).find())) return true;
        if (creation && (contains(m, "github") || contains(m, "repository") || contains(m, "git clone"))) return true;
        return false;
    }

    private static boolean isClearlyConversational(String message) {
        String m = message.toLowerCase(Locale.ROOT);
        return m.matches("(?s).*(kahani batao|story batao|kaun hai|kon hai|kais[ae] hai|kaise (bana|banate|banaye)|how to (make|build|create)|review do|samjhao|explain|meaning kya|kya hota hai|kya hai|what is|what are|ke baare me batao|ke bare me batao|ke baare mein batao|ke bare mein batao|recommendations?|suggest karo).*" );
    }


    private static String previousUserTurn(List<String> messages, String current) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            String candidate = clean(messages.get(i));
            if (!candidate.isEmpty() && !candidate.equalsIgnoreCase(current)) return candidate;
        }
        return "";
    }

    /**
     * Treat a repeated product noun as a short continuation only when it refers
     * to the currently saved project. A fresh lone noun remains ambiguous, and
     * a conversational interruption still prevents stale-goal reactivation.
     */
    private static boolean refersToActiveGoalNoun(String message, String activeGoal) {
        if (!hasBareCreationNoun(message)) return false;
        java.util.Set<String> current = matchedProductNouns(message);
        if (current.isEmpty()) return false;
        java.util.Set<String> active = matchedProductNouns(activeGoal);
        for (String noun : current) if (active.contains(noun)) return true;
        return false;
    }

    private static java.util.Set<String> matchedProductNouns(String text) {
        java.util.Set<String> values = new java.util.HashSet<>();
        java.util.regex.Matcher matcher = APP_NOUN.matcher(clean(text));
        while (matcher.find()) {
            String noun = matcher.group().toLowerCase(Locale.ROOT).trim();
            if (!noun.equals("app") && !noun.equals("application")) values.add(noun);
        }
        return values;
    }

    private static boolean isConstraintOnly(String message) {
        String m = message.toLowerCase(Locale.ROOT);
        boolean hasConstraint = m.matches("(?s).*(kotlin|java|termux|android|mobile|phone|offline|online|apk|build|gradle|ui|ux|animation|design|github|blender|python|android studio|dark mode|theme|history|database|button|screen|feature|sound|login|api|responsive).*" );
        return hasConstraint && !EXECUTE.matcher(m).find();
    }

    private static boolean hasBareCreationNoun(String message) {
        String m = message.toLowerCase(Locale.ROOT).trim();
        return m.matches("(?i)(calculator|stopwatch|timer|todo(?:\\s+list)?|school\\s+management(?:\\s+system)?|inventory(?:\\s+manager)?|expense\\s+tracker|budget\\s+tracker|app|application|apk|python|script|blender|house|website|game|project|code|3d\\s+model|photo\\s+editor|video\\s+editor|pdf\\s+(?:reader|editor)|document\\s+scanner|voice\\s+recorder)")
                || m.matches("(?i)(?:calculator|stopwatch|timer|todo|notes|weather|camera|shopping|attendance|chat|drawing|flashcard|restaurant|delivery|booking)\\s+app");
    }

    private static boolean contains(String text, String term) {
        return text.toLowerCase(Locale.ROOT).contains(term);
    }

    private static String clean(String text) {
        return text == null ? "" : text.trim().replaceAll("\\s+", " ");
    }

}
