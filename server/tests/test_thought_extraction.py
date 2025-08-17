import datetime
import logging
import re

from server.daemon.thought_extraction import ThoughtList, ThoughtModel, extract_thoughts
from server.tests import utils


@utils.require_local_ollama
def test_thought_extraction() -> None:
    test_text = """
For the Q4 launch: finish the onboarding flow mockups by next Wednesday; legal review must happen
after design sign-off but before we send the beta invite; send beta to the waitlist on 11/15 (Friday);
order 50 hoodies for the team two weeks before launch; book the auditorium for the demo day Dec 3,
10am–noon; remember that Claire prefers Zoom, not Meet; I want to tell the story starting with
failed experiments; retro with the data team the week after launch.
"""

    thought_list = extract_thoughts(test_text, utils.local_ollama_model_options())

    logging.info(thought_list.model_dump_json(indent=2))

    # --- Structure / typing ---
    assert isinstance(thought_list.thoughts, list)
    assert 4 <= len(thought_list.thoughts) <= 20  # reasonable bounds
    assert all(isinstance(t, ThoughtModel) for t in thought_list.thoughts)

    # Each item has required fields & sane values
    for t in thought_list.thoughts:
        assert isinstance(t.thought, str)
        assert t.thought.strip()
        assert isinstance(t.todo, bool)

        # If we have a due date, it should be in the future.
        if t.dueDate is not None:
            assert isinstance(t.dueDate, datetime.date)
            assert t.dueDate >= datetime.datetime.now(datetime.UTC)

    # --- Content signals (not exact wording) ---
    # At least one TODO about onboarding/mockups
    assert _has_keyword(thought_list, "onboarding") or _has_keyword(
        thought_list, "mockup"
    )

    # There should be at least one dated item (11/15 or Dec 3 are in the note)
    assert any(t.dueDate for t in thought_list.thoughts)

    # We expect a preference (non-todo) about Zoom/Meet
    assert _has_keyword(thought_list, "zoom") or _has_keyword(thought_list, "meet")

    # We expect an item about ordering hoodies (todo=True)
    assert any(
        ("hoodie" in t.thought.lower()) and t.todo for t in thought_list.thoughts
    )

    # There should be at least one scheduling/admin item (auditorium/demo day OR retro)
    assert (
        _has_keyword(thought_list, "auditorium")
        or _has_keyword(thought_list, "demo")
        or _has_keyword(thought_list, "retro")
    )

    # --- Basic consistency checks ---
    # No duplicate normalized thoughts
    normalized = {
        re.sub(r"\s+", " ", t.thought.strip().lower()) for t in thought_list.thoughts
    }
    assert len(normalized) == len(thought_list.thoughts)


def _has_keyword(thought_list: ThoughtList, *keywords: str) -> bool:
    kws = [k.lower() for k in keywords]
    for t in thought_list.thoughts:
        s = t.thought.lower()
        if all(k in s for k in kws):
            return True
    return False
