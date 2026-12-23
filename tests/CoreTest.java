import com.test.agent.core.*;
import java.util.ArrayList;

public class CoreTest {
    static int fail = 0, total = 0;

    static void check(String name, Object got, Object expected) {
        total++;
        if (!String.valueOf(got).equals(String.valueOf(expected))) {
            fail++;
            System.out.println("FAIL " + name + "\n  got      " + got + "\n  expected " + expected);
        }
    }

    static void route(String in, String expected) {
        CommandRouter.Plan p = CommandRouter.route(in);
        check(in, p.kind == CommandRouter.Kind.ACTIONS ? p.actions.toString() : p.kind.name(), expected);
    }

    static void read(String in, String kind, String rest) {
        Understand.Result r = Understand.read(in, 12 * 3600);
        check(in, r.kind + " " + r.rest, kind + " " + rest);
    }

    static void here(String in, String expected) {
        CommandRouter.Plan p = CommandRouter.inApp(in);
        check("screen: " + in, p == null ? "TALK" : p.kind == CommandRouter.Kind.ACTIONS ? p.actions.toString() : p.kind.name(), expected);
    }

    static void goal(String name, String message, String savedGoal, String savedKind, String[] recent,
                     GoalResolver.Kind expectedKind, boolean expectedExecution, boolean expectedContinuation,
                     boolean expectedAmbiguous) {
        java.util.List<String> history = new java.util.ArrayList<>();
        if (recent != null) java.util.Collections.addAll(history, recent);
        GoalResolver.Resolution r = GoalResolver.resolve(message, savedGoal, savedKind, history);
        check(name + " kind", r.kind, expectedKind);
        check(name + " execution", r.executionRequired, expectedExecution);
        check(name + " continuation", r.continuation, expectedContinuation);
        check(name + " ambiguous", r.ambiguous, expectedAmbiguous);
    }

    public static void main(String[] args) {
        check("chat", ToolReply.read("Termux me bahut commands hain").kind, "");
        check("run", ToolReply.read("RUN: ls -la").arg, "ls -la");
        check("multi", ToolReply.read("RUN: cat > a.py <<'EOF'\nprint(1)\nEOF").arg.split("\n").length, 3);
        check("mixed case tool", ToolReply.read("Tool: s0_list_directory {\"path\": \"/\"}").kind, "TOOL");
        check("lower tool arg", ToolReply.read("tool: s0_read_file {\"path\":\"a\"}").arg, "s0_read_file {\"path\":\"a\"}");
        check("bold tool", ToolReply.read("**Tool:** s0_list_directory {}").arg, "s0_list_directory {}");
        check("upper tool", ToolReply.read("TOOL: s0_list_directory {}").arg, "s0_list_directory {}");
        check("prose tool", ToolReply.read("Tool: Android Studio use karo").kind, "");
        check("prose run", ToolReply.read("Run: ./gradlew assembleDebug").kind, "");
        check("root path", com.test.agent.core.ToolPath.fix("/", true), "~");
        check("home var", com.test.agent.core.ToolPath.fix("$HOME/projects/a", false), "~/projects/a");
        check("home braces", com.test.agent.core.ToolPath.fix("${HOME}", true), "~");
        check("real path", com.test.agent.core.ToolPath.fix("~/x", false), "~/x");
        check("similar var", com.test.agent.core.ToolPath.fix("$HOMEX/a", false), "$HOMEX/a");
        flowChecks();
        chatLogChecks();
        check("refuse", ToolReply.refuses("Main ek calculator APK bana nahi sakta hoon."), true);
        check("refuse2", ToolReply.refuses("APK build karna sambhav nahi hai"), true);
        check("no refuse", ToolReply.refuses("Ho gaya, APK Download folder me hai."), false);
        check("danger", ToolReply.dangerous("rm -rf ~"), true);
        check("danger simple rm", ToolReply.dangerous("rm old.apk"), true);
        check("danger find delete", ToolReply.dangerous("find . -name '*.tmp' -delete"), true);
        check("danger git clean", ToolReply.dangerous("git clean -fd"), true);
        check("danger package remove", ToolReply.dangerous("pkg uninstall python"), true);
        check("danger ordinary install", ToolReply.dangerous("pkg install python"), false);
        check("danger ordinary list", ToolReply.dangerous("ls -la"), false);
        check("danger inline python execution", ToolReply.dangerous("python -c 'import os; os.remove(\"x\")'"), true);
        check("danger inline shell execution", ToolReply.dangerous("bash -c 'echo test'"), true);
        check("danger inline node execution", ToolReply.dangerous("node -e 'console.log(1)'"), true);
        check("danger inline interpreter after chain", ToolReply.dangerous("cd project && python -c 'print(1)'"), true);
        check("safe python script file", ToolReply.dangerous("python main.py"), false);
        // Commands that failed in the user's chat log
        check("link1", FollowUp.isLinkRequest("Qwen ka open weight llm 3b ka link do jo phone pe chal sake"), true);
        check("link1 words", FollowUp.subject("Qwen ka open weight llm 3b ka link do jo phone pe chal sake"), "Qwen open weight llm 3b phone");
        check("link2", FollowUp.isLinkRequest("website on maat karo link do"), true);
        check("link2 words", FollowUp.subject("website on maat karo link do"), "");
        check("link click is not a request", FollowUp.isLinkRequest("link pe click karo"), false);
        check("link send is not a request", FollowUp.isLinkRequest("whatsapp pe ammi ko link bhejo"), false);
        check("more news", FollowUp.isFollowUp("or koi news"), true);
        check("image dikhao", FollowUp.isFollowUp("image dikhao"), true);
        check("web search se", FollowUp.isFollowUp("web search se dikhao"), true);
        check("subject", FollowUp.subject("Taj Mahal kaisa dikhta hai"), "Taj Mahal");
        route("termux Open karo or ek MCP server set-up karo", "[MCP_SETUP]");
        route("termux mcp server setup karo", "[MCP_SETUP]");
        route("termux on karo or usme ek project bannao school management ka", "AGENT");
        route("termux me python install karo", "AGENT");
        route("ammi ko WhatsApp pe by bol do", "[OPEN_TARGET whatsapp, TAP search, TYPE ammi, WAIT, TAP_CONTACT ammi, WAIT, TYPE by, SEND ammi: by]");
        check("wa open first", CommandRouter.route("whatsapp kholo aur ammi ko hi bhejo").actions.get(2).arg, "ammi");
        check("wa open only", CommandRouter.route("whatsapp open karo").actions.toString(), "[OPEN_TARGET whatsapp]");
        check("wa ki", CommandRouter.route("whatsapp pe ammi ko bol do ki main aa raha hu").actions.get(6).arg, "main aa raha hu");
        route("youtube kholo aur lofi chalao", "[OPEN_URL https://www.youtube.com/results?search_query=lofi, PLAY_FIRST]");
        route("website on mat karo", "CHAT");

        // Given from the floating chat, about the app on screen
        here("search karo", "[TAP search]");
        here("isme sad song search karo", "[SEARCH_BOX sad song]");
        here("sad song chalao", "[SEARCH_BOX sad song, WAIT, PLAY_FIRST]");
        here("hello likho", "[TYPE hello]");
        here("send karo", "[SEND]");
        here("like karo", "[TAP like]");
        here("video pause karo", "[TAP pause]");
        here("ammi wali chat kholo", "[TAP ammi]");
        here("settings option select karo", "[TAP settings]");
        here("pehla video chalao", "[PLAY_FIRST]");
        here("next reel", "[SCROLL_DOWN]");
        here("is form ko bharo", "AGENT");
        here("kaise ho", "TALK");
        here("comments dikhao", "[TAP comment]");
        here("is video ko watch later me daalo", "AGENT");
        here("ek joke banao", "TALK");
        check("in whatsapp", CommandRouter.route("whatsapp pe rahul ko hi bhejo").actions.get(2).arg, "rahul");
        here("mujhe ek joke sunao", "TALK");
        here("hinglish me baat karo", "TALK");
        here("ek leave application likh do", "TALK");

        // Nicknames and ask-once
        check("teach", String.join("=", Contacts.teach("ammi ka whatsapp naam Mom hai")), "ammi=Mom");
        check("teach nickname", String.join("=", Contacts.teach("Rahul Sharma ka nickname Raju hai")), "Raju=Rahul Sharma");
        check("plain name is not a contact", Contacts.teach("mera naam Shahnawaz hai"), "null");
        Contacts book = new Contacts();
        book.put("ammi", "Mom", false);
        check("first time asks", book.trusted("ammi", "Mom"), false);
        book.put("ammi", "Mom", true);
        check("then remembered", Contacts.parse(book.text()).trusted("Ammi", "mom"), true);
        check("other chat asks", book.trusted("ammi", "Mom Office"), false);
        check("nickname without app name", book.withWhatsApp("ammi ko by bol do"), "whatsapp pe ammi ko by bol do");
        check("unknown name untouched", book.withWhatsApp("sir ko by bol do"), "sir ko by bol do");

        // Short forms, and message text left alone
        route("wp kholo", "[OPEN_TARGET whatsapp]");
        route("yt pe lofi chalao", "[OPEN_URL https://www.youtube.com/results?search_query=lofi, PLAY_FIRST]");
        route("youtube open kr do", "[OPEN_TARGET youtube]");
        check("body kept", CommandRouter.route("whatsapp pe Rahul ko fb dekh bhejo").actions.get(6).arg, "fb dekh");
        check("share this link stays on screen", FollowUp.isLinkRequest("is page ka link share karo"), false);

        // MCP address
        check("url local", CommandRouter.mcpUrl(" 127.0.0.1:8765/mcp "), "http://127.0.0.1:8765/mcp");
        check("url remote", CommandRouter.mcpUrl("abc.trycloudflare.com/mcp"), "https://abc.trycloudflare.com/mcp");
        check("url as typed", CommandRouter.mcpUrl("https://x.dev/mcp"), "https://x.dev/mcp");

        route("youtube kholo", "[OPEN_TARGET youtube]");
        route("bhai whatsapp app khol do", "[OPEN_TARGET whatsapp]");
        route("google.com kholo", "[OPEN_URL https://google.com]");
        route("chrome me google.com kholo", "[OPEN_URL https://google.com]");
        route("youtube pe arijit songs chalao", "[OPEN_URL https://www.youtube.com/results?search_query=arijit+songs, PLAY_FIRST]");
        route("flipkart.com par jaake shoes search karo", "[OPEN_URL https://www.flipkart.com/search?q=shoes]");
        route("chrome kholo aur phir neeche scroll karo", "[OPEN_TARGET chrome, SCROLL_DOWN]");
        route("niche ki taraf scroll karo", "[SCROLL_DOWN]");
        route("upar scroll karo", "[SCROLL_UP]");
        route("wapas jao", "[BACK]");
        route("Login button dabao", "[TAP Login]");
        route("'hello ji' likho", "[TYPE hello ji]");
        route("screen pe kya likha hai", "[READ_SCREEN]");
        route("play store se vlc install karo", "[INSTALL_STORE vlc]");
        route("whatsapp install kar do", "[INSTALL_APP whatsapp]");
        route("accessibility on karo", "[ACCESS]");
        route("apk install karo", "[INSTALL_PICK]");
        route("https://x.com/a.apk apk install karo", "[INSTALL_URL https://x.com/a.apk]");
        route("ek leave application likh do", "CHAT");
        route("python me loop samjhao", "CHAT");
        route("is website pe form bharo", "AGENT");

        read("ruko", "STOP", "");
        read("sab band karo", "STOP_ALL", "");
        read("abhi kya kar rahe ho", "STATUS", "");
        read("pichla kaam kya tha", "HISTORY", "");
        read("phir se karo", "REPEAT", "");
        read("aage karo", "CONTINUE", "");
        read("yaad rakhna ki meri dukaan 10 baje khulti hai", "MEM_ADD", "meri dukaan 10 baje khulti hai");
        read("kya yaad hai", "MEM_LIST", "");
        read("chai wali baat bhool jao", "MEM_FORGET", "chai");
        read("sab kuch bhool jao", "MEM_CLEAR", "");
        read("2 minute baad home pe jao", "SCHEDULE", "home pe jao");
        read("youtube kholo 10 second baad", "SCHEDULE", "youtube kholo");
        read("shaam 6 baje youtube kholo", "SCHEDULE", "youtube kholo");
        check("6 baje from noon", Understand.read("shaam 6 baje youtube kholo", 12 * 3600).delayMs, 6 * 3600 * 1000L);
        read("abhi turant youtube kholo", "URGENT", "youtube kholo");
        read("iske baad wapas jao", "NORMAL", "wapas jao");
        read("youtube kholo", "NORMAL", "youtube kholo");

        check("name", MemoryRules.capture("mera naam Shahnawaz hai"), "Name: Shahnawaz");
        check("like", MemoryRules.capture("mujhe chai pasand hai"), "Likes: chai");
        check("secret", MemoryRules.capture("mera password abc123 hai"), "null");
        check("question", MemoryRules.capture("mera naam kya hai?"), "null");

        check("no search", SearchPolicy.queries("kaise ho bhai", "", 0), "[]");
        check("compare", SearchPolicy.queries("iphone 17 vs pixel 10 price", "", 0).size(), 2);
        check("follow up", SearchPolicy.queries("uski price kya hai", "pixel 10", 0), "[pixel 10 price]");
        check("when asked", SearchPolicy.queries("aaj ki news", "", 1), "[]");
        check("off", SearchPolicy.queries("news search karo", "", 2), "[]");

        check("cmd youtube on karo", CommandRouter.route("youtube on karo").kind, "ACTIONS");
        check("cmd youtube on kro", CommandRouter.route("youtube on kro").kind, "ACTIONS");
        check("cmd youtube khol do", CommandRouter.route("youtube khol do").kind, "ACTIONS");
        check("cmd youtube chalu kar do", CommandRouter.route("youtube chalu kar do").kind, "ACTIONS");
        check("cmd accessibility on karo", CommandRouter.route("accessibility on karo").kind, "ACTIONS");
        check("talk", CommandRouter.route("hinglish me batt karo").kind, "CHAT");
        check("model chat", CommandRouter.fromModel("CHAT"), "null");
        check("calc", com.test.agent.core.Calc.answer("292929 + 2929-28*900 batao kitna hua total"), "292929+2929-28*900 = 270658");
        check("not calc", com.test.agent.core.Calc.answer("12-12-2026"), "null");
        check("typo", CommandRouter.route("teemux install karo").actions.get(0).arg, "termux");
        check("wa", CommandRouter.route("whatsapp pe Rahul ko kaise ho bhejo").actions.size(), "8");
        check("wa2", CommandRouter.route("Rahul ko whatsapp pe hello aur bye bhejo").actions.get(6).arg, "hello aur bye");
        check("app search", CommandRouter.route("spotify me arijit search karo").actions.size(), "2");
        check("wa msg", CommandRouter.route("Rahul ko whatsapp pe message karo ki main late hu").actions.get(6).arg, "main late hu");
        check("wa en", CommandRouter.route("send hello to Rahul on whatsapp").actions.get(2).arg, "Rahul");
        check("parse", PromptKit.parse("TAP 3"), "TAP #3");
        check("prompt has memory", PromptKit.chat(new ArrayList<>(), "hi", "", "- Name: A\n", "").contains("Name: A"), true);

        // v19 task intent: implicit app creation, context-aware refinements, and no stale-goal hijacking.
        goal("android calculator", "calculator app banao", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("calculator without apk words", "calculator bana do", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("calculator natural build phrase", "calculator app bana ke do", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("calculator app without apk build words", "calculator app banana hai", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("calculator natural banana hai phrasing", "ek calculator banana hai", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("music app natural banana hai phrasing", "mujhe music app banani hai", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("calculator app name alone implies app task", "calculator app", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("named android calculator implies app task", "Android ke liye calculator", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("phone target implies app task", "phone ke liye calculator", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("music app name alone implies app task", "music app", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("weather app phrase implies app task", "weather app", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("AI assistant app phrase implies app task", "AI assistant app", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("stopwatch app inferred without apk", "stopwatch bana do", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("school management app inferred", "school management system bana do", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("inventory app inferred", "inventory manager create karo", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("timer app bare noun asks", "timer", "Stopwatch app banao", "ANDROID_APP", null,
                GoalResolver.Kind.CHAT, false, false, true);
        goal("apk alone is ambiguous", "apk", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.CHAT, false, false, true);
        goal("fresh calculator noun asks instead of executing", "calculator", "", "", null,
                GoalResolver.Kind.CHAT, false, false, true);
        goal("photo editor inferred", "photo editor bana do", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("pdf reader app inferred", "pdf reader app create karo", "", "", null,
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("website creation remains source project", "website banao", "", "", null,
                GoalResolver.Kind.CODE_ARTIFACT, true, false, false);
        goal("html page creation remains source project", "HTML page create karo", "", "", null,
                GoalResolver.Kind.CODE_ARTIFACT, true, false, false);
        goal("new blender task replaces app", "Blender mein 3D house banao", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.BLENDER_3D, true, false, false);
        goal("kotlin explanation is not app followup", "Kotlin kya hota hai", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("dark mode refinement inherits app", "dark mode bhi rakhna", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.ANDROID_APP, true, true, false);
        goal("python question replaces stale app", "Python kya hota hai", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("calculator apk no build word", "calculator apk", "", "", new String[]{"calculator app"},
                GoalResolver.Kind.ANDROID_APP, true, false, false);
        goal("termux followup", "Termux mein", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.ANDROID_APP, true, true, false);
        goal("kotlin followup", "Kotlin mein likho", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.ANDROID_APP, true, true, false);
        goal("ui followup", "UI animation bhi", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.ANDROID_APP, true, true, false);
        goal("unrelated story is not project continuation", "Alice in Borderland ki story batao", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("side conversation blocks implicit stale followup", "dark mode bhi", "Calculator app banao", "ANDROID_APP",
                new String[]{"Alice in Borderland ki story batao", "dark mode bhi"},
                GoalResolver.Kind.CHAT, false, false, false);
        goal("explicit continue resumes after side conversation", "isko continue karo", "Calculator app banao", "ANDROID_APP",
                new String[]{"Alice in Borderland ki story batao", "isko continue karo"},
                GoalResolver.Kind.ANDROID_APP, true, true, false);
        goal("bare calculator ambiguous", "calculator", "", "", null,
                GoalResolver.Kind.CHAT, false, false, true);
        goal("matching bare noun continues active app", "calculator", "Calculator app banao", "ANDROID_APP",
                new String[]{"calculator app banao", "calculator"}, GoalResolver.Kind.ANDROID_APP, true, true, false);
        goal("python project intent", "Python script banao", "", "", null,
                GoalResolver.Kind.PYTHON_PROJECT, true, false, false);
        goal("python code intent", "Python mein loop likho", "", "", null,
                GoalResolver.Kind.PYTHON_PROJECT, true, false, false);
        goal("python learning remains chat", "Python me loop samjhao", "", "", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("git project intent", "GitHub se repo clone karo", "", "", null,
                GoalResolver.Kind.GIT_PROJECT, true, false, false);
        goal("blender intent", "Blender mein 3D house banao", "", "", null,
                GoalResolver.Kind.BLENDER_3D, true, false, false);
        goal("termux task intent", "Termux mein ek folder school banao", "", "", null,
                GoalResolver.Kind.TERMUX_TASK, true, false, false);
        goal("leave application remains chat", "Ek leave application likh do", "", "", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("calculator knowledge remains chat", "calculator ka formula samjhao", "", "", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("calculator app explanation remains chat", "calculator app ke baare mein batao", "", "", null,
                GoalResolver.Kind.CHAT, false, false, false);
        goal("android app review remains chat", "calculator app kaisa hai", "Calculator app banao", "ANDROID_APP", null,
                GoalResolver.Kind.CHAT, false, false, false);

        goal("blender scene name implies creation", "Blender mein low-poly house", "", "", null,
                GoalResolver.Kind.BLENDER_3D, true, false, false);
        goal("blender deliverable before blender mention", "ghar ka 3D model Blender mein", "", "", null,
                GoalResolver.Kind.BLENDER_3D, true, false, false);
        goal("blender Hindi room inference", "Blender mein ek kamra", "", "", null,
                GoalResolver.Kind.BLENDER_3D, true, false, false);
        goal("blender explanation stays chat", "Blender kya hota hai", "", "", null,
                GoalResolver.Kind.CHAT, false, false, false);

        java.util.Set<String> fsCaps = new java.util.HashSet<>(); fsCaps.add("filesystem");
        java.util.Set<String> androidCaps = new java.util.HashSet<>(); androidCaps.add("android_build");
        java.util.Set<String> blenderCaps = new java.util.HashSet<>(); blenderCaps.add("blender");
        java.util.Set<String> gitCaps = new java.util.HashSet<>(); gitCaps.add("repository");
        check("capability general filesystem for android", CapabilityPolicy.relevant(GoalResolver.Kind.ANDROID_APP, "fs", fsCaps), true);
        check("capability android build only android", CapabilityPolicy.relevant(GoalResolver.Kind.ANDROID_APP, "builder", androidCaps), true);
        check("capability android hidden from blender", CapabilityPolicy.relevant(GoalResolver.Kind.BLENDER_3D, "builder", androidCaps), false);
        check("capability blender only blender", CapabilityPolicy.relevant(GoalResolver.Kind.BLENDER_3D, "bridge", blenderCaps), true);
        check("capability blender hidden from android", CapabilityPolicy.relevant(GoalResolver.Kind.ANDROID_APP, "bridge", blenderCaps), false);
        check("capability git only git", CapabilityPolicy.relevant(GoalResolver.Kind.GIT_PROJECT, "clone", gitCaps), true);
        check("capability git hidden from python", CapabilityPolicy.relevant(GoalResolver.Kind.PYTHON_PROJECT, "clone", gitCaps), false);
        check("legacy filesystem tool", CapabilityPolicy.relevant(GoalResolver.Kind.CODE_ARTIFACT, "read_file", java.util.Collections.<String>emptySet()), true);
        check("unknown untagged tool filtered", CapabilityPolicy.relevant(GoalResolver.Kind.CODE_ARTIFACT, "unknown", java.util.Collections.<String>emptySet()), false);

        check("MCP old server unsupported version uses legacy fallback", McpProtocolPolicy.shouldFallbackToLegacy("Unsupported protocol version: 2026-07-28"), true);
        check("MCP discovery method not found uses legacy fallback", McpProtocolPolicy.shouldFallbackToLegacy("Method not found: server/discover (-32601)"), true);
        check("MCP discovery HTTP 404 uses legacy fallback", McpProtocolPolicy.shouldFallbackToLegacy("HTTP 404"), true);
        check("MCP authentication failure does not downgrade", McpProtocolPolicy.shouldFallbackToLegacy("HTTP 403 Forbidden"), false);
        check("MCP network timeout does not downgrade", McpProtocolPolicy.shouldFallbackToLegacy("Connection timed out"), false);

        check("Gradle wrapper build is recognized", AndroidBuildPolicy.isBuildCommand("./gradlew :app:assembleDebug"), true);
        check("Termux cta build is recognized", AndroidBuildPolicy.isBuildCommand("cta build ~/projects/calc"), true);
        check("lightweight builder is recognized", AndroidBuildPolicy.isBuildCommand("bash ~/mkapk.sh ~/projects/calc"), true);
        check("aapt2 link is recognized", AndroidBuildPolicy.isBuildCommand("aapt2 link --manifest AndroidManifest.xml"), true);
        check("d8 dex generation is recognized", AndroidBuildPolicy.isBuildCommand("d8 --min-api 26 --output dex classes"), true);
        check("zipalign is recognized", AndroidBuildPolicy.isBuildCommand("zipalign -f 4 in.apk out.apk"), true);
        check("apksigner sign is recognized", AndroidBuildPolicy.isBuildCommand("apksigner sign --ks debug.keystore app.apk"), true);
        check("which aapt2 is not a build", AndroidBuildPolicy.isBuildCommand("which aapt2"), false);
        check("aapt2 version is not a build", AndroidBuildPolicy.isBuildCommand("aapt2 --version"), false);
        check("read-only ls keeps build state", AndroidBuildPolicy.invalidatesBuildAttempt("ls -la build/outputs/apk"), false);
        check("read-only toolchain inspection keeps build state", AndroidBuildPolicy.invalidatesBuildAttempt("which java && java -version"), false);
        check("file redirection invalidates build state", AndroidBuildPolicy.invalidatesBuildAttempt("cat > MainActivity.java <<'EOF'\nclass MainActivity {}\nEOF"), true);
        check("source script execution invalidates build state", AndroidBuildPolicy.invalidatesBuildAttempt("python generate.py"), true);

        check("staged android exposes workspace inspection first", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "list_directory", 0, false, false, false, false, false), true);
        check("staged android hides shell before inspection", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "shell_exec", 0, false, false, false, false, false), false);
        check("staged android exposes shell after inspection", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "shell_exec", 1, false, false, false, false, false), true);
        check("staged android hides job polling before job exists", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "job_status", 4, false, false, false, false, false), false);
        check("staged android exposes job polling after job exists", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "job_logs", 4, true, true, false, false, false), true);
        check("staged android exposes apk verification at final stage", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "verify_apk", 2, false, false, true, false, false), true);
        check("staged android permits explicit apk verification", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_BUILD, "verify_apk", 0, false, false, false, true, false), true);
        check("staged android hides verification before build", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "verify_apk", 8, false, false, false, false, false), false);
        check("staged android waits for background build completion", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "verify_apk", 8, true, true, true, false, false), false);
        check("staged android exposes verification after build completion", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "verify_apk", 8, true, false, true, false, false), true);
        check("staged android hides file writing until inspection", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "write_file", 0, false, false, false, false, false), false);
        check("staged blender hides from android", ToolExposurePolicy.exposed(GoalResolver.Kind.ANDROID_APP, "blender_run_python", 5, true, false, false, false, false), false);
        check("staged blender starts with bridge status", ToolExposurePolicy.exposed(GoalResolver.Kind.BLENDER_3D, "blender_status", 0, false, false, false, false, false), true);
        check("staged blender script requires authenticated ready bridge", ToolExposurePolicy.exposed(GoalResolver.Kind.BLENDER_3D, "blender_run_python", 5, true, false, false, false, false), false);
        check("staged blender script exposed after bridge auth", ToolExposurePolicy.exposed(GoalResolver.Kind.BLENDER_3D, "blender_run_python", 5, true, false, false, false, true), true);
        check("termux direct operation can expose shell after preflight", ToolExposurePolicy.exposed(GoalResolver.Kind.TERMUX_TASK, "shell_exec", 0, false, false, false, false, false), true);
        check("stop job only when pending", ToolExposurePolicy.exposed(GoalResolver.Kind.TERMUX_TASK, "stop_job", 2, true, false, false, false, false), false);

        check("low battery blocks package install", ResourcePolicy.shouldPause(true, "shell_exec", "pkg install python"), true);
        check("low battery blocks package upgrade", ResourcePolicy.shouldPause(true, "shell_exec", "pkg upgrade"), true);
        check("low battery blocks git clone", ResourcePolicy.shouldPause(true, "start_background_job", "git clone https://example.invalid/repo"), true);
        check("low battery blocks gradle build", ResourcePolicy.shouldPause(true, "start_background_job", "./gradlew assembleDebug"), true);
        check("low battery allows source edit", ResourcePolicy.shouldPause(true, "shell_exec", "mkdir -p app/src && touch MainActivity.java"), false);
        check("charging allows build", ResourcePolicy.shouldPause(false, "start_background_job", "./gradlew assembleDebug"), false);
        check("low battery blocks native AAPT2 compilation", ResourcePolicy.shouldPause(true, "shell_exec", "aapt2 link --manifest AndroidManifest.xml"), true);
        check("low battery does not block file tool", ResourcePolicy.shouldPause(true, "write_file", ""), false);

        WorkflowPlan.Plan androidPlan = WorkflowPlan.forTask(GoalResolver.resolve(
                "calculator app banao", "", "", new ArrayList<String>()));
        check("android workflow builds", androidPlan.stages.stream().anyMatch(x -> x.toLowerCase().contains("build the apk")), true);
        check("android workflow verifies", androidPlan.stages.stream().anyMatch(x -> x.toLowerCase().contains("verification")), true);
        check("android workflow no irrelevant tool gate", androidPlan.gates.stream().anyMatch(x -> x.toLowerCase().contains("blender")) , false);
        WorkflowPlan.Plan blenderPlan = WorkflowPlan.forTask(GoalResolver.resolve(
                "Blender mein 3D house banao", "", "", new ArrayList<String>()));
        check("blender plan bridge", blenderPlan.stages.stream().anyMatch(x -> x.contains("authenticated local bridge")), true);

        System.out.println((total - fail) + "/" + total + " passed");
        if (fail > 0) System.exit(1);
    }

    /** A scripted model and phone: replays what went wrong in a real chat. */
    private static final class Fake implements com.test.agent.core.AgentLoop.Host {
        final java.util.ArrayDeque<String> model = new java.util.ArrayDeque<>();
        final java.util.List<String> ran = new java.util.ArrayList<>(), said = new java.util.ArrayList<>();
        final java.util.Map<String, String> memory = new java.util.HashMap<>();
        final java.util.List<String> prompts = new java.util.ArrayList<>();
        int calls, retries, keeps;
        public String generate(String p, String before) { prompts.add(p); calls++; return model.isEmpty() ? "Ho gaya." : model.poll(); }
        public void keep(String t) { keeps++; }
        public void retry() { retries++; }
        public void say(String t) { said.add(t); }
        public long fileCard(String path, String content, boolean edit) { return 1; }
        public boolean fits(String p) { return true; }
        public java.util.Map<String, Object> parse(String j) { return new java.util.LinkedHashMap<>(); }
        public String field(String j, String n) { return ""; }
        public String tool(String a, java.util.Map<String, Object> args) {
            ran.add(a + (args.containsKey("command") ? " " + args.get("command") : args.containsKey("path") ? " " + args.get("path") : ""));
            return "{\"exit_code\": 0}";
        }
        public long card(String t, String c) { return 2; }
        public void cardUpdate(long id, String r, String s) { }
        public void working() { }
        public boolean approve(String q) { return true; }
        public boolean cancelled() { return false; }
        public void pause(long ms) { }
        public boolean lowBattery() { return false; }
        public String search(String q) { return ""; }
        public String images(String q) { return ""; }
        public String remember(String f) { return ""; }
        public String asset(String n) { return "#"; }
        public String load(String k) { return memory.getOrDefault(k, ""); }
        public void save(String k, String v) { memory.put(k, v); }
    }

    private static Fake play(boolean connected, String request, String... replies) {
        Fake f = new Fake();
        java.util.Collections.addAll(f.model, replies);
        java.util.List<com.test.agent.core.AgentLoop.Tool> tools = new java.util.ArrayList<>();
        if (connected) for (String n : new String[]{"phone_status", "write_file", "shell_exec", "delete_path"})
            tools.add(new com.test.agent.core.AgentLoop.Tool(n, n + "() - test", "read_only", true));
        try {
            new com.test.agent.core.AgentLoop(f, tools).run(request, new java.util.ArrayList<>(), "");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        return f;
    }

    private static void chatLogChecks() {
        Fake f = play(true, "hello", "RUN: rm -rf ~", "Hello! Kaise ho?");
        check("hello runs nothing", f.ran.size(), 0);
        check("hello is answered by the model again", f.calls, 2);
        f = play(true, "termux me connection check karo", "TOOL: phone_status {}", "Juda hua hai.");
        check("model checks the connection", f.ran.toString(), "[phone_status]");
        f = play(true, "dekho kitne tools or skills hai tumhre pass", "Mere paas ye tools hain.");
        check("tools question goes to the model", f.calls, 1);
        String p = f.prompts.get(0);
        check("rules are a real system turn", p.startsWith("<start_of_turn>system\n"), true);
        check("model is told every ability", p.contains("create and edit files, run Termux commands"), true);
        check("model sees a greeting example", p.contains("<start_of_turn>user\nhello<end_of_turn>"), true);
        check("user words are not mixed with rules", p.contains("<start_of_turn>user\ndekho kitne tools"), true);
        f = play(true, "google ko ping karo", "RUN\nping google.com");
        check("RUN without colon runs", f.ran.get(0), "shell_exec ping -c 4 google.com");
        f = play(true, "calculator banno basic or apk build karo", "RUN\n# File: ~/agent-projects/calc/calculator.py\n```python\nx = 1\n```");
        check("python refused for an apk", f.ran.size(), 0);
        f = play(true, "calculator banao", "# File: ~/agent-projects/calc/a.py\n```python\nx = 1\n```");
        check("hash File header writes", f.ran.get(0), "write_file ~/agent-projects/calc/a.py");
        f = play(true, "zip me do", "s0_write_file ~/c.zip \"placeholder\"", "RUN: python -m zipfile -c c.zip calc");
        check("bare tool text is corrected", f.ran.get(0), "shell_exec python -m zipfile -c c.zip calc");
        f = play(true, "connection ka code theek karo", "RUN: rm -rf ~/agent-projects");
        check("delete blocked unless asked", f.ran.size(), 0);
        f = play(true, "thinking test karo", "<think>RUN: rm x</think>\nRUN: ls");
        check("thinking is never executed", f.ran.get(0), "shell_exec ls");
        f = play(false, "apk build karo", "Termux me cta enable-full-control chalao.");
        check("no shell: model is told what to say", f.prompts.get(0).contains("cta enable-full-control"), true);
        check("no examples of abilities that are off", f.prompts.get(0).contains("google ko ping"), false);
        check("goal kept for later", f.memory.get("pending_goal"), "apk build karo");

        com.test.agent.core.ReplyView v = com.test.agent.core.ReplyView.read("Banata hoon.\nFILE: ~/a/M.java\n```java\nclass M {", false);
        check("speech has no code", v.speech, "Banata hoon.");
        check("file tokens go to the card", v.files.get(0).content, "class M {\n");
        check("unfinished file", v.files.get(0).done, false);
        v = com.test.agent.core.ReplyView.read("Check karta hoon.\nRUN\nping google.com", false);
        check("command is not spoken", v.speech, "Check karta hoon.");
        v = com.test.agent.core.ReplyView.read("Ok\nFILE: ~/agent-pro", false);
        check("no card for half a path", v.files.size(), 0);
        check("half a header is not spoken", v.speech, "Ok");
        check("half typed marker hidden", com.test.agent.core.ReplyView.read("Ok\nFIL", false).speech, "Ok");
        check("loose run backtick hidden", com.test.agent.core.ReplyView.read("Check karta hoon.\nrun `ls -la`", false).speech, "Check karta hoon.");

        // New provider intelligence and UX stability checks
        f = play(true, "termux ka connection check karo", "run `s0_list_directory(\".\")`", "TOOL: phone_status {}", "Termux connected hai.");
        check("loose run backtick retried via retry()", f.retries, 1);
        check("loose run backtick then runs tool", f.ran.toString(), "[phone_status]");
        f = play(false, "MCP connection check karo", "Termux MCP connected nahin hai.");
        check("disconnected prompt states MCP is not connected", f.prompts.get(0).contains("Termux MCP is NOT connected"), true);
        f = play(true, "calculator app banao", "TOOL: phone_status {}", "Ready.");
        check("GoalResolver/WorkflowPlan included in prompt", f.prompts.get(0).contains("Task goal:"), true);
    }

    private static void flowChecks() {
        check("files", com.test.agent.core.FileBlocks.read("FILE: ~/p/a.py\n```python\nprint(\"hi\")\n```").get(0)[1], "print(\"hi\")\n");
        check("cut file", com.test.agent.core.FileBlocks.unfinished("FILE: a.py\n```\nprint("), true);
        check("second cut", com.test.agent.core.FileBlocks.unfinished("FILE: a\n```\nx\n```\nFILE: b\n```\ny"), true);
        check("outside path", com.test.agent.core.FileBlocks.read("FILE: ../../x\n```\na\n```").size(), 0);
        check("code is not action", ToolReply.read(com.test.agent.core.FileBlocks.strip("FILE: a.sh\n```\nRUN: rm -rf x\n```")).kind, "");
        check("run stops at blank", ToolReply.read("RUN: ls -la\n\nYe files dikhayega.").arg, "ls -la");
        check("run fence", ToolReply.read("RUN:\n```bash\nmkdir a\n```\nHo jayega.").arg, "mkdir a");
        check("plain lower tool", ToolReply.read("tool: list_directory {}").kind, "TOOL");
        String para = "Yeh ek lamba paragraph hai jo model ne do baar likh diya hai bilkul same.";
        check("repeat", com.test.agent.core.Dedupe.paragraphs(para + "\n\n" + para), para);
        check("prose kept", ToolReply.read("Pehle dekhta hoon.\nTOOL: s0_list_directory {}").prose, "Pehle dekhta hoon.");
    }
}
