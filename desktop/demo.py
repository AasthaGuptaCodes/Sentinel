"""Local desktop interface for the SENTINEL demo."""

import tkinter as tk
from tkinter import ttk

from .journey import Event, Settings
from .replay import ROUTES, SCENARIOS, Frame, replay


REPLAY_SPEED = 30
STATUS_TEXT = {
    "near": "Near an expected route",
    "away": "Away from expected routes",
    "uncertain": "Route uncertain",
    "paused": "Location updates paused",
}
MEASUREMENTS = (
    ("route_margin_m", "Route margin (m)"),
    ("off_route_s", "Off-route wait (sec)"),
    ("route_recovery_s", "Time near route to reset (sec)"),
    ("stop_radius_m", "Stop radius (m)"),
    ("stop_s", "Long-stop wait (sec)"),
    ("stop_accuracy_m", "Stop accuracy limit (m)"),
    ("gap_s", "GPS gap timeout (sec)"),
    ("reading_interval_s", "GPS reading interval (sec)"),
)


def time_label(seconds: int) -> str:
    minutes, seconds = divmod(seconds, 60)
    return f"{minutes:02d}:{seconds:02d}"


def nudge_message(event: Event) -> str:
    if event.kind == "off_route":
        return f"Your cab has been away from the expected routes for {event.elapsed_s} seconds."
    if event.kind == "stop":
        minutes, seconds = divmod(event.elapsed_s, 60)
        if minutes and seconds:
            duration = f"{minutes} min {seconds} sec"
        elif minutes:
            duration = f"{minutes} min"
        else:
            duration = f"{seconds} sec"
        return f"Your cab has been in roughly the same place for {duration}."
    return "Location updates paused."


class Demo:
    def __init__(self, root: tk.Tk):
        self.root = root
        root.title("SENTINEL · Trip replay")
        root.minsize(830, 560)
        root.columnconfigure(0, weight=1)
        root.rowconfigure(0, weight=1)
        self.pending = None
        self.frame = None

        display = ttk.Frame(root, padding=16)
        display.grid(row=0, column=0, sticky="nsew")
        display.columnconfigure(0, weight=1)
        display.rowconfigure(2, weight=1)
        self.status = tk.StringVar(value="Ready to replay")
        self.clock = tk.StringVar(value="00:00")
        ttk.Label(display, textvariable=self.status, font=("Segoe UI", 16)).grid(
            row=0, column=0, sticky="w"
        )
        ttk.Label(display, textvariable=self.clock).grid(row=1, column=0, sticky="w")
        self.canvas = tk.Canvas(display, width=565, height=295, background="#f1f5f9",
                                highlightthickness=0)
        self.canvas.grid(row=2, column=0, sticky="nsew", pady=(8, 4))
        self.canvas.bind("<Configure>", self.draw_map)
        ttk.Label(display, text="Main route (blue)   ·   Alternate route (green)").grid(
            row=3, column=0, sticky="w"
        )
        ttk.Label(display, text="Nudges").grid(row=4, column=0, sticky="w", pady=(10, 0))
        timeline_frame = ttk.Frame(display)
        timeline_frame.grid(row=5, column=0, sticky="ew")
        timeline_frame.columnconfigure(0, weight=1)
        self.timeline = tk.Listbox(timeline_frame, height=5)
        self.timeline.grid(row=0, column=0, sticky="ew")
        scrollbar = ttk.Scrollbar(timeline_frame, command=self.timeline.yview)
        scrollbar.grid(row=0, column=1, sticky="ns")
        self.timeline.configure(yscrollcommand=scrollbar.set)

        controls = ttk.Frame(root, padding=16)
        controls.grid(row=0, column=1, sticky="ns")
        self.scenario = tk.StringVar(value="Demo trip")
        ttk.Label(controls, text="Trip").grid(sticky="w")
        ttk.Combobox(controls, textvariable=self.scenario, values=list(SCENARIOS),
                     state="readonly").grid(sticky="ew", pady=(0, 8))

        defaults = Settings()
        self.entries = {}
        for field, label in MEASUREMENTS:
            ttk.Label(controls, text=label).grid(sticky="w")
            value = tk.StringVar(value=str(getattr(defaults, field)))
            self.entries[field] = value
            ttk.Entry(controls, textvariable=value).grid(sticky="ew")

        self.switches = {}
        for kind, label in (
            ("off_route", "Off-route nudge"),
            ("stop", "Long-stop nudge"),
            ("gap", "Missing GPS nudge"),
        ):
            enabled = tk.BooleanVar(value=True)
            self.switches[kind] = enabled
            ttk.Checkbutton(controls, text=label, variable=enabled).grid(sticky="w")

        ttk.Button(controls, text="Start replay", command=self.start).grid(
            sticky="ew", pady=(8, 0)
        )
        self.feedback = tk.StringVar(value="Settings apply when a replay starts.")
        ttk.Label(controls, textvariable=self.feedback, wraplength=210).grid(
            sticky="w", pady=(4, 0)
        )

    def start(self):
        try:
            values = {field: int(value.get()) for field, value in self.entries.items()}
            settings = Settings(**values)
        except ValueError as error:
            self.feedback.set(str(error) if "invalid literal" not in str(error)
                              else "Enter a whole number in each field.")
            return

        if self.pending is not None:
            self.root.after_cancel(self.pending)
            self.pending = None
        self.enabled = {kind for kind, switch in self.switches.items() if switch.get()}
        self.timeline.delete(0, tk.END)
        self.frames = replay(SCENARIOS[self.scenario.get()], settings)
        self.feedback.set(f"Replaying at {REPLAY_SPEED}×. Start again to apply changes.")
        self.show_frame(next(self.frames))

    def show_frame(self, frame: Frame):
        self.pending = None
        self.frame = frame
        self.status.set(STATUS_TEXT[frame.status])
        self.clock.set(time_label(frame.time_s))
        self.draw_map()
        for event in frame.events:
            if event.kind in self.enabled:
                self.timeline.insert(tk.END, f"{time_label(event.time_s)}  {nudge_message(event)}")
                self.timeline.see(tk.END)

        upcoming = next(self.frames, None)
        if upcoming is None:
            self.feedback.set("Replay complete.")
            return
        delay_ms = round((upcoming.time_s - frame.time_s) * 1000 / REPLAY_SPEED)
        self.pending = self.root.after(max(1, delay_ms), self.show_frame, upcoming)

    def draw_map(self, _event=None):
        self.canvas.delete("all")
        width, height = self.canvas.winfo_width(), self.canvas.winfo_height()
        scale = max(0.01, min((width - 48) / 900, (height - 48) / 320))

        def canvas_point(point):
            x, y = point
            return width / 2 + (x - 450) * scale, height / 2 + (y - 220) * scale

        for route, color in zip(ROUTES, ("#2563eb", "#169466")):
            coordinates = [value for point in route for value in canvas_point(point)]
            self.canvas.create_line(*coordinates, fill=color, width=3)

        if self.frame is None:
            return
        x, y = canvas_point(self.frame.position)
        colors = {"near": "#123956", "away": "#a34414", "uncertain": "#8a6418", "paused": "#64748b"}
        if self.frame.status == "paused":
            self.canvas.create_text(x, y - 18, text="Last known position", fill="#334155")
        self.canvas.create_oval(
            x - 6, y - 6, x + 6, y + 6, fill=colors[self.frame.status], outline="white"
        )


def main():
    window = tk.Tk()
    Demo(window)
    window.mainloop()


if __name__ == "__main__":
    main()
