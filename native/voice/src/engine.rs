use std::collections::VecDeque;
use std::path::Path;
use tinyasr::{Models, Transcription, Vad, VadState, lid};

pub const FRAME: usize = 512; // Silero's 32 ms of mono audio at 16 kHz
const LEAD_IN: usize = 10 * FRAME;
const MAX_SAMPLES: usize = 10 * tinyasr::SAMPLE_RATE as usize;
// Allow longer mid-utterance pauses once a command has several seconds of speech.
const SHORT_PAUSE: usize = 16;
const LONG_PAUSE: usize = 22;

#[repr(i32)]
pub enum Event {
    None = 0,
    Speech = 1,
    End = 2,
}

pub struct Engine {
    vad: Vad,
    vad_state: VadState,
    lead_in: VecDeque<f32>,
    audio: Vec<f32>,
    voiced: usize,
    quiet: usize,
    lid: Option<lid::Model>,
    en: Option<Models>,
    bn: Option<Models>,
    previous: Option<String>,
}

impl Engine {
    pub fn open(dir: &Path, language: &str) -> Result<Self, String> {
        let vad_path = dir.join("silero_vad.onnx");
        let vad = Vad::from_onnx(&std::fs::read(&vad_path).map_err(|e| e.to_string())?)?;
        let load = |file: &str| -> Result<Models, String> {
            let mut model = Models::load_file(dir.join(file), &vad_path)?;
            model.set_threads(2);
            Ok(model)
        };
        let (en, bn, lid) = match language {
            "en" => (Some(load("en-ru-uk.tzf")?), None, None),
            "bn" => (None, Some(load("bn.tzf")?), None),
            "auto" => (
                Some(load("en-ru-uk.tzf")?),
                Some(load("bn.tzf")?),
                Some(lid::Model::from_file(dir.join("tinylid.bin"))?),
            ),
            _ => return Err("Unsupported voice language".into()),
        };
        Ok(Self {
            vad,
            vad_state: VadState::new(),
            lead_in: VecDeque::with_capacity(LEAD_IN),
            audio: Vec::new(),
            voiced: 0,
            quiet: 0,
            lid,
            en,
            bn,
            previous: None,
        })
    }

    pub fn push(&mut self, pcm: &[i16; FRAME]) -> Event {
        let frame = pcm.map(|s| f32::from(s) / 32768.0);
        let probability = self.vad.chunk(&mut self.vad_state, &frame);
        if self.audio.is_empty() {
            // Preserve consonants before VAD confirms the start of speech.
            if self.lead_in.len() == LEAD_IN {
                self.lead_in.drain(..FRAME);
            }
            self.lead_in.extend(frame);
            self.voiced = if probability >= 0.6 {
                self.voiced + 1
            } else {
                0
            };
            if self.voiced >= 2 {
                self.audio.extend(self.lead_in.drain(..));
                return Event::Speech;
            }
            return Event::None;
        }

        self.audio.extend(frame);
        self.quiet = if probability < 0.35 {
            self.quiet + 1
        } else {
            0
        };
        let speech_end = self.audio.len() - self.quiet * FRAME;
        let pause = if speech_end < 2 * tinyasr::SAMPLE_RATE as usize {
            SHORT_PAUSE
        } else {
            LONG_PAUSE
        };
        if self.quiet >= pause || self.audio.len() >= MAX_SAMPLES {
            Event::End
        } else {
            Event::None
        }
    }

    pub fn reset(&mut self) {
        self.audio.clear();
        self.lead_in.clear();
        self.vad_state = VadState::new();
        self.voiced = 0;
        self.quiet = 0;
    }

    pub fn finish(&mut self, wake: bool) -> Result<String, String> {
        if self.audio.is_empty() {
            return Ok(String::new());
        }
        let audio = std::mem::take(&mut self.audio);
        let speech_end = audio.len() - self.quiet * FRAME;
        self.reset();

        let mut lang = if let Some(lid) = &self.lid {
            let (guess, confidence) = lid
                .detect(&audio[..speech_end], &["en", "bn"])
                .ok_or("Language identification failed")?;
            if !wake && speech_end < 2 * tinyasr::SAMPLE_RATE as usize && confidence < 0.65 {
                self.previous.clone().unwrap_or(guess)
            } else {
                guess
            }
        } else if self.bn.is_some() {
            "bn".into()
        } else {
            "en".into()
        };
        let mut text = self.transcribe(&audio, &lang, wake)?;
        if text.is_empty() && self.lid.is_some() {
            lang = if lang == "en" { "bn" } else { "en" }.into();
            text = self.transcribe(&audio, &lang, wake)?;
        }
        if !wake && !text.is_empty() {
            self.previous = Some(lang);
        }
        Ok(text)
    }

    fn transcribe(&self, audio: &[f32], lang: &str, wake: bool) -> Result<String, String> {
        let model = if lang == "bn" { &self.bn } else { &self.en };
        let mut asr = Transcription::new(model.as_ref().ok_or("Missing voice model")?, lang, 4)?;
        asr.set_context_phrases(
            match (lang, wake) {
                ("bn", true) => &["হেই ভাইরা", "হে ভিরা", "ইউটিউব", "ক্রোম", "উইন্ডো", "সিনেমা"],
                ("bn", false) => &["ইউটিউব", "ক্রোম", "উইন্ডো", "সিনেমা"],
                (_, true) => &[
                    "Hey Vyra", "Hey Vira", "YouTube", "Chrome", "window", "cinema",
                ],
                (_, false) => &["YouTube", "Chrome", "window", "cinema"],
            },
            1.5,
        );
        asr.push(audio);
        asr.finish();
        let mut text = String::new();
        for word in asr.flatten() {
            if !word.join && !text.is_empty() {
                text.push(' ');
            }
            text.push_str(&word.text);
        }
        // TinyASR marks an unfinished sentence with an ellipsis. Commands end at VAD.
        Ok(text.trim().trim_end_matches("...").trim_end().to_string())
    }
}
