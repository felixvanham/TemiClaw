import time

import numpy as np
from flask import Flask, request, jsonify
from faster_whisper import WhisperModel

# ---------------- Settings you can change ----------------

# "base" = fastest, "small" = balanced, "medium" = more accurate but slower.
MODEL_SIZE = "small"

# 1 = fastest, 5 = more accurate but slower.
BEAM_SIZE = 1

# A hint for Whisper about the topic and the words you expect.
# Put words and names in here that it often gets wrong.
# If Whisper starts repeating words from this text, delete the text (set it to "").
INITIAL_PROMPT = (
    "Dit is een gesprek in het Nederlands tussen een patiënt en een zorgrobot. "
    "Onderwerpen: gezondheid, medicijnen, pijn, afspraken, de huisarts en de zorgverlener."
)

# -----------------------------------------------------------

app = Flask(__name__)
model = WhisperModel(MODEL_SIZE, device="cpu", compute_type="int8")


@app.route("/")
def home():
    return "Whisper server is running"


@app.route("/transcribe", methods=["POST"])
def transcribe():
    start = time.time()
    # The app sends raw 16-bit audio, 16000 Hz, mono
    audio = np.frombuffer(request.data, dtype=np.int16).astype(np.float32) / 32768.0
    segments, info = model.transcribe(
        audio,
        language="nl",
        beam_size=BEAM_SIZE,
        vad_filter=True,
        initial_prompt=INITIAL_PROMPT or None,
        condition_on_previous_text=False,
        without_timestamps=True,
    )
    text = " ".join(s.text.strip() for s in segments).strip()
    print("Heard: %s   (%.1f seconds of audio, took %.1f s)" % (text, len(audio) / 16000, time.time() - start))
    return jsonify({"text": text})


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8000)