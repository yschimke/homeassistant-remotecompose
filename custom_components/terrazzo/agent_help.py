"""What helps Terrazzo's chat agent past its limits, and what it tells the person when it can't get past
one: Home Assistant's cap on tool rounds, a short reply limit, a small model, missing AI tools.

Free of Home Assistant imports, like `agent_turn.py`, so it is tested on its own
(home-assistant/test/agent_help_test.py). `dashboard_agent.py` runs it.
"""
import re

# Every AI integration of Home Assistant stops an agent that is still calling tools after this many
# rounds (`MAX_TOOL_ITERATIONS`), and the person gets no answer at all.
ROUNDS = 10
# So a turn works in parts of fewer: the agent is told to stop here, and Terrazzo has it carry on.
PART = 8
MAX_PARTS = 3
# No new part after this many seconds: the apps wait three minutes for a reply.
MAX_SECONDS = 100

# How the agent ends a part that isn't the last.
CARRY_ON = "CARRY ON"
_CARRY_ON = re.compile(r"\s*[*_`]*\bCARRY ON\b[*_`.]*\s*$")

HAND_OVER = "hand_over"
EXPLAIN_LIMIT = "explain_limit"

HAND_OVER_SPEC = {
    "name": HAND_OVER,
    "description": (
        "Passes the person's request to a stronger model, which sees this conversation and carries on "
        "with your tools. The person sees one reply. It costs more, so do simple requests yourself."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "reason": {
                "type": "string",
                "description": "What is hard about it, what you did and what you found, in a sentence or two.",
            }
        },
        "required": ["reason"],
    },
    "annotations": {"readOnlyHint": True},
}

# What an agent can be short of, as `explain_limit` takes it.
NEEDS = ("history", "automations", "devices", "settings", "stronger_model", "other")

EXPLAIN_LIMIT_SPEC = {
    "name": EXPLAIN_LIMIT,
    "description": (
        "Says what would let you do something you can't, from how you are really set up in this Home "
        "Assistant, so you can tell the person their next option instead of only that you can't."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "need": {
                "type": "string",
                "enum": list(NEEDS),
                "description": (
                    "What you lack: history (what get_history doesn't have, such as logs), automations "
                    "(making or changing one), devices (one you can see but not control), settings "
                    "(renaming, rooms, other settings), stronger_model (it is too hard), or other."
                ),
            }
        },
        "required": ["need"],
    },
    "annotations": {"readOnlyHint": True},
}


def tools_prompt(hands_over):
    """What the agent is told of `explain_limit` and, when it [hands_over], `hand_over`."""
    lines = []
    if hands_over:
        lines.append(
            "- hand_over passes a request to a stronger model. Use it, before you give up or guess, when a "
            "request needs a plan of many steps, a new or redesigned dashboard, or working out why "
            "something happened, or when your own attempt didn't work. Not for simple requests, and not when "
            "what's missing is a tool: a stronger model has the same tools as you."
        )
    lines.append(
        "- Before you tell the person you can't do something in their home, look with the tools you "
        "have. If you still can't, call explain_limit and give them the next option it returns, in your own words."
    )
    return "\n".join(lines)


def steps_prompt():
    """What the agent is told of the cap on tool rounds."""
    return (
        f"Home Assistant cuts you off without a reply after {ROUNDS} rounds of tool calls. Call independent "
        f"tools together in one round. If a request needs more than {PART} rounds, stop at {PART} and "
        f"write what is done and what is left, with {CARRY_ON} as the last line: you then get {ROUNDS} more "
        "rounds, and the person sees only your final reply."
    )


def round_note(used):
    """What a tool result adds in round [used] (from 1), or None while there is room."""
    if used < PART:
        return None
    return (
        f"Round {used} of {ROUNDS}. Stop calling tools now and reply: the result if you are done, else what is "
        f"done and what is left, with {CARRY_ON} as the last line."
    )


def split_reply(speech):
    """[speech] without a closing CARRY ON, and whether it had one."""
    text = str(speech or "")
    found = _CARRY_ON.search(text)
    return (text[: found.start()].rstrip(), True) if found else (text, False)


def carry_on_text(part):
    """What the agent is asked for part [part] (from 2) of a turn."""
    last = " This is the last part, so finish with a reply for the person." if part >= MAX_PARTS else ""
    return (
        "Carry on from where you stopped, without repeating what is done. In your final reply, tell the "
        f"person everything you did for this request.{last}"
    )


def take_over_text(asked, reason):
    """What the stronger agent is asked when the first one passes [asked] on."""
    why = f" It said: {reason}" if reason else ""
    return (
        f"The person asked: {asked}\n\nA smaller model started on this, in the conversation above, and passed it "
        f"to you.{why}\n\nFinish it, checking what was really done, and reply to the person. Don't mention the handover."
    )


# Why a turn failed.
SHORT = "short_answers"  # The reply hit its length limit.
STEPS = "steps"  # Still calling tools at Home Assistant's cap.
CREDIT = "credit"
KEY = "key"
MODEL = "model"  # The service has no such model.
LONG_CHAT = "long_chat"
BUSY = "busy"
OFFLINE = "offline"
UNKNOWN = "unknown"

_CAUSES = (
    (CREDIT, re.compile(r"credit balance|insufficient[_ ](quota|funds)|exceeded your current quota|billing", re.I)),
    (KEY, re.compile(r"\b401\b|authentication.{0,10}error|invalid.{0,10}api.?key|incorrect api key", re.I)),
    (MODEL, re.compile(r"model.{0,60}(not.?found|does not exist|not exist|retired)|not_found_error.{0,40}model", re.I)),
    (LONG_CHAT, re.compile(r"prompt is too long|context.?(length|window)|maximum context", re.I)),
    (SHORT, re.compile(r"output token limit|max(imum)?[_ ]output[_ ]tokens|Reason: \S*MAX_TOKENS", re.I)),
    (
        BUSY,
        re.compile(
            r"\b(503|429|529)\b|service unavailable|resource[_ ]exhausted|overloaded|rate.?limit"
            r"|too many requests|try again later",
            re.I,
        ),
    ),
    (OFFLINE, re.compile(r"connection error|cannot connect|timed? ?out|error talking to", re.I)),
)

# The service can't be asked to explain these: it isn't answering, or won't for this chat.
CANT_ASK = frozenset({CREDIT, KEY, MODEL, LONG_CHAT, BUSY, OFFLINE})
# A stronger model, with its own longer limit, may get past these.
WORTH_A_STRONGER_MODEL = frozenset({SHORT, STEPS, UNKNOWN})


def cause(text, rounds=0):
    """Why a turn failed: from its error's [text], and the [rounds] of tool calls it made. The cap on
    rounds has no words of its own: Home Assistant only says it got no response."""
    text = str(text or "")
    if rounds >= ROUNDS and ("unable to get response" in text.lower() or not text):
        return STEPS
    return next((name for name, words in _CAUSES if words.search(text)), UNKNOWN)


def told(why, plain):
    """What the person reads of a failure: [plain] is its own words (`agent_turn.plain_failure`)."""
    return {
        SHORT: "My reply hit its length limit before it was finished.",
        STEPS: "This took more steps than Home Assistant allows for one message.",
        MODEL: "The AI service doesn't have the model this agent is set to.",
        OFFLINE: "Home Assistant couldn't reach the AI service.",
    }.get(why) or plain or "The agent couldn't answer."


def explain_text(said, option):
    """Asks the agent to explain the failure the person is told as [said]; [option] is what
    Terrazzo knows would help."""
    return (
        f"Your last turn ended without a reply to the person. Reason: {said}"
        + (f" What would help: {option}" if option else "")
        + " In at most three short sentences and without calling tools, tell them what you had already done or "
        "changed, if anything, and their next option. They have already read the reason: don't repeat it."
    )


# Where an administrator does what Terrazzo can't do for them, on their Home Assistant.
TERRAZZO_PATH = "/config/integrations/integration/terrazzo"
EXPOSE_PATH = "/config/voice-assistants/expose"
AUTOMATIONS_PATH = "/config/automation/dashboard"

# The fixes Terrazzo makes itself when an administrator taps them (`terrazzo/agent/fix`).
FIX_LONGER = "longer_answers"
FIX_STRONGER = "stronger_model"
FIX_CONTROL = "control"


def _advice(kind, text, label=None, fix=None, path=None):
    return {"kind": kind, "text": text, "label": label, "fix": fix, "path": path}


def _longer(setup):
    return _advice(
        SHORT,
        f"{setup['name']}'s replies are kept short, which can cut off a dashboard it is drafting. Allowing longer "
        "answers fixes that; they cost more when it writes one.",
        "Allow longer answers",
        fix=FIX_LONGER,
    )


def _stronger(setup):
    return _advice(
        "stronger_model",
        f"{setup['name']} uses {setup['model'] or 'a small model'}. Terrazzo can keep it for everyday requests and "
        f"pass harder ones to {setup['stronger']}, which costs more for those.",
        f"Use {setup['stronger']} for harder requests",
        fix=FIX_STRONGER,
    )


def advice(why, setup):
    """The next option after [why], a failure's cause or one of [NEEDS], for the agent's [setup]
    (`dashboard_agent.agent_setup`): `{kind, text, label, fix, path}`, where an administrator taps
    [label] and Terrazzo makes [fix], or the app opens [path]. None when nothing would help."""
    if why == SHORT and setup["short_answers"]:
        return _longer(setup)
    if why == MODEL or why == KEY:
        what = "a model the service has" if why == MODEL else "a new key"
        return _advice(why, f"Give {setup['name']} {what} in its integration.", "Open its settings", path=setup["path"])
    if why in ("history", "settings"):
        if setup["home_tools"]:
            return None
        if setup["has_home_tools"]:
            what = "logs and older history" if why == "history" else "names, rooms and settings"
            return _advice(
                why,
                f"Home Assistant has tools for {what} that {setup['name']} doesn't have on. In Terrazzo, choose "
                "Reconfigure, then AI agents. With them it can control every device and answers administrators only.",
                "Open Terrazzo's settings",
                path=TERRAZZO_PATH,
            )
        return None
    if why == "automations":
        return _advice(
            why,
            "No agent in Home Assistant can make automations yet. They are made on its Automations page.",
            "Open Automations",
            path=AUTOMATIONS_PATH,
        )
    if why == "devices":
        if setup["control"] is False:
            return _advice(
                why,
                f"{setup['name']} isn't allowed to switch devices.",
                "Let it switch devices",
                fix=FIX_CONTROL,
            )
        if setup["home_tools"]:
            return None
        return _advice(
            why,
            f"{setup['name']} controls only the devices shared with Assist. Share this one to let it.",
            "Choose shared devices",
            path=EXPOSE_PATH,
        )
    if why in (STEPS, UNKNOWN, SHORT, "stronger_model") and setup["stronger"] and not setup["has_stronger"]:
        return _stronger(setup)
    if why == STEPS:
        return _advice(why, "Ask for it in smaller parts, one change at a time.")
    return None


def ahead(setup):
    """What to flag to an administrator before anything fails: a short limit first, then a small
    model with nothing to pass harder requests to."""
    if setup["short_answers"]:
        return _longer(setup)
    if setup["stronger"] and not setup["has_stronger"]:
        return _stronger(setup)
    return None


def shown(found, admin):
    """[found] as the app gets it: only an administrator is offered to do it."""
    if found is None or admin:
        return found
    return {**found, "text": f"{found['text']} An administrator can do that.", "label": None, "fix": None, "path": None} \
        if found["label"] else found


def explained(need, setup, admin):
    """What `explain_limit` answers the agent about [need]."""
    found = advice(need, setup)
    if found is None:
        return {
            "next_option": "No setting of yours would help. Say plainly what you can't do, and what they could do "
            "in Home Assistant itself instead, if you know."
        }
    who = "The person can do this: the app shows a button for it under your reply." if admin and found["label"] else (
        "Only an administrator can do this, and the person isn't one." if found["label"] else ""
    )
    return {"next_option": found["text"], **({"who": who} if who else {})}
