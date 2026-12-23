package com.test.agent.core;

/** One thing the agent can do. Pure Java, no Android imports. */
public final class Action {
    public enum Type {
        OPEN_URL, OPEN_TARGET, TAP, TAP_CONTACT, MCP_SETUP, TYPE, SEARCH_BOX, PLAY_FIRST, SCROLL_DOWN, SCROLL_UP, SWIPE_LEFT, SWIPE_RIGHT,
        BACK, HOME, RECENTS, NOTIFICATIONS, WAIT, READ_SCREEN, INSTALL_APP, INSTALL_STORE, INSTALL_GITHUB,
        INSTALL_URL, INSTALL_PICK, ACCESS, SEND, DONE
    }

    public final Type type;
    public final String arg;

    public Action(Type type, String arg) {
        this.type = type;
        this.arg = arg == null ? "" : arg.trim();
    }

    public Action(Type type) {
        this(type, "");
    }

    /** Works on whatever is on screen, so our own chat must be out of the way. */
    public boolean needsScreen() {
        switch (type) {
            case TAP: case TAP_CONTACT: case TYPE: case SEARCH_BOX: case PLAY_FIRST: case SCROLL_DOWN: case SCROLL_UP:
            case SWIPE_LEFT: case SWIPE_RIGHT: case BACK: case READ_SCREEN: case SEND:
                return true;
            default:
                return false;
        }
    }

    public String label() {
        switch (type) {
            case OPEN_URL: return "Opening website: " + arg;
            case OPEN_TARGET: return "Opening: " + arg;
            case TAP: return "Tapping: " + arg;
            case TAP_CONTACT: return "Chat khol raha hoon: " + arg;
            case MCP_SETUP: return "Termux MCP server set-up";
            case TYPE: return "Typing: " + arg;
            case SEARCH_BOX: return "Search box me: " + arg;
            case PLAY_FIRST: return "Playing the first video";
            case SCROLL_DOWN: return "Neeche scroll";
            case SCROLL_UP: return "Upar scroll";
            case SWIPE_LEFT: return "Left swipe";
            case SWIPE_RIGHT: return "Right swipe";
            case BACK: return "Going back";
            case HOME: return "Home screen";
            case RECENTS: return "Recent apps";
            case NOTIFICATIONS: return "Opening notifications";
            case SEND: return "Sending message";
            case WAIT: return "Waiting for page to load";
            case READ_SCREEN: return "Reading the screen";
            case INSTALL_APP: return "Checking app: " + arg;
            case INSTALL_STORE: return "Installing from Play Store: " + arg;
            case INSTALL_GITHUB: return "Installing from official GitHub: " + arg;
            case INSTALL_URL: return "APK download + install";
            case INSTALL_PICK: return "APK file chuniye";
            case ACCESS: return "Accessibility settings";
            default: return "Task complete";
        }
    }

    @Override
    public String toString() {
        return arg.isEmpty() ? type.name() : type.name() + " " + arg;
    }
}
