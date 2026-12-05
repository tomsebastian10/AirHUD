/**
 * Generates an in-memory 24-second ambient harmonic WAV Blob URL so the HTML5 <audio>
 * element plays reliably offline with real timeline scrubbing and volume control.
 */
export function createAmbientAudioBlobUrl(durationSec = 24): string {
  const sampleRate = 22050;
  const numSamples = Math.floor(sampleRate * durationSec);
  const buffer = new ArrayBuffer(44 + numSamples * 2);
  const view = new DataView(buffer);

  writeString(view, 0, "RIFF");
  view.setUint32(4, 36 + numSamples * 2, true);
  writeString(view, 8, "WAVE");
  writeString(view, 12, "fmt ");
  view.setUint32(16, 16, true); // PCM
  view.setUint16(20, 1, true);  // linear PCM
  view.setUint16(22, 1, true);  // mono
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeString(view, 36, "data");
  view.setUint32(40, numSamples * 2, true);

  // Soft 4-chord ambient progression (Cmaj7 -> Am7 -> Fmaj7 -> G6)
  const chords = [
    [261.63, 329.63, 392.0, 493.88],
    [220.0, 261.63, 329.63, 392.0],
    [174.61, 220.0, 261.63, 329.63],
    [196.0, 246.94, 293.66, 329.63]
  ];

  for (let i = 0; i < numSamples; i++) {
    const t = i / sampleRate;
    const chordIdx = Math.floor((t / durationSec) * chords.length) % chords.length;
    const chord = chords[chordIdx];
    const chordPos = (t % (durationSec / chords.length)) / (durationSec / chords.length);
    const envelope = Math.sin(Math.PI * chordPos) * 0.55 + 0.45;
    const pulse = 0.72 + 0.28 * Math.sin(2 * Math.PI * 1.5 * t);

    let sample = 0;
    for (let j = 0; j < chord.length; j++) {
      sample += Math.sin(2 * Math.PI * chord[j] * t) / chord.length;
    }
    // Gentle sub-harmonic warmth
    sample = (sample * 0.78 + Math.sin(2 * Math.PI * (chord[0] / 2) * t) * 0.22) * envelope * pulse;

    const pcm = Math.max(-1, Math.min(1, sample * 0.42));
    view.setInt16(44 + i * 2, Math.round(pcm * 32767), true);
  }

  const blob = new Blob([buffer], { type: "audio/wav" });
  return URL.createObjectURL(blob);
}

function writeString(view: DataView, offset: number, str: string): void {
  for (let i = 0; i < str.length; i++) {
    view.setUint8(offset + i, str.charCodeAt(i));
  }
}

