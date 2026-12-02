"""Constants for the Tick integration."""

from __future__ import annotations

DOMAIN = "tick"

CONF_URL = "url"
CONF_API_KEY = "api_key"

# A trigger is a config subentry: a clear name, and optionally an entity and the state it must change to.
SUBENTRY_TRIGGER = "trigger"
CONF_NAME = "name"
CONF_ENTITY_ID = "entity_id"
CONF_TO_STATE = "to_state"
# Optional conditions: only after the entity stayed in the state this long (seconds), and only between two times.
CONF_FOR = "for"
CONF_AFTER = "after"
CONF_BEFORE = "before"
# How the trigger counts when a task in Tick waits for a time AND this trigger: only while the state lasts
# ("Sam and Alex together"), or once it has happened ("Post delivered"). A trigger without an entity is always "once".
CONF_COUNTS = "counts"
COUNTS_WHILE = "while"
COUNTS_ONCE = "once"

# Fired on the event bus after Tick handled a trigger: {trigger, name, notified}.
EVENT_TRIGGER_FIRED = "tick_trigger_fired"


def signal_fired(entry_id: str) -> str:
    """Dispatcher signal: a trigger of this config entry went off."""
    return f"{DOMAIN}_{entry_id}_fired"
