import ctypes
import logging
import os
import threading

from server.config import SERVER_NO_GUI, SERVER_NO_INTERACTIVE_TTY

def display_info(title: str, info: str) -> None:
    logging.info(f"{title}: {info}")

    if SERVER_NO_GUI.get():
        return None

    def _show_code_dialog():
        ctypes.windll.user32.MessageBoxW(None, info, title, 0)

    t = threading.Thread(target=_show_code_dialog, daemon=True)
    t.start()

def prompt_for_input(prompt: str) -> str | None:
    """Try to prompt the user for input."""

    ret = prompt_gui_windows(prompt, prompt)
    if ret is None:
        ret = prompt_console(prompt)

    return ret

def prompt_gui_windows(title: str, prompt: str, initial: str = "") -> str | None:
    """Try a simple Windows GUI prompt (tkinter). Returns None if unavailable/cancelled."""
    if SERVER_NO_GUI.get():
        return None

    if os.name != "nt":
        return None
    try:
        import tkinter as tk
        from tkinter import simpledialog
        root = tk.Tk()
        root.withdraw()
        root.attributes("-topmost", True)
        value = simpledialog.askstring(title, prompt, initialvalue=initial)
        root.destroy()
        if value is None:
            return None
        value = value.strip()
        return value or None
    except Exception:
        return None

def prompt_console(prompt: str) -> str | None:
    """Fallback console prompt."""
    if SERVER_NO_INTERACTIVE_TTY.get():
        return None
    try:
        value = input(prompt).strip()
        return value or None
    except (EOFError, KeyboardInterrupt):
        return None