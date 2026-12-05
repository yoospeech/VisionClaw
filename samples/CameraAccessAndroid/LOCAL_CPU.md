# Local CPU Live prototype

Download the standard Gemma 4 E2B IT .litertlm file from https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm (not an NPU build). Copy to Downloads and select Load model. Allow space for both the original and the app-private copy.

Start Live opens a continuous 16 kHz mono microphone stream. Energy VAD uses 20 ms frames, approximately 240 ms prefix, 100 ms speech onset (160 ms during playback), 600 ms endpoint silence, and a 15 s utterance cap. Device AEC and noise suppression are requested where available. Latest camera frame is attached at endpoint when enabled. Gemma streams text; punctuation-delimited clauses are queued to offline Android TTS. During playback or generation, detected speech stops TTS and cancels generation. A cancelled generation resets conversation context before the next turn. End Live stops the microphone and output.

This is system-level full-duplex-style interaction, not a native simultaneous audio-token model. Energy VAD can mis-trigger on echo/noise; hardware AEC availability and Bluetooth routing vary. TTS is clause-streamed, not a native streaming waveform model. Korean/English offline voices must be installed. No remote inference or gateway login is used by the local screen. Existing cloud classes remain for future migration.

Build and physical Fold8 runtime tests are still required. Test microphone lifecycle, echo rejection, interruption, context exhaustion, camera registration, offline TTS, latency, heat and memory. No GPU/NPU path.
