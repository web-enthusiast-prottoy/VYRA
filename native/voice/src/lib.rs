mod engine;

use engine::{Engine, FRAME};
use jni::JNIEnv;
use jni::objects::{JObject, JShortArray, JString};
use jni::sys::{jboolean, jint, jstring};
use std::cell::RefCell;
use std::path::Path;
use std::ptr;

// Kotlin keeps the entire session on one worker. No raw native handles cross JNI.
thread_local! {
    static ENGINE: RefCell<Option<Engine>> = const { RefCell::new(None) };
}

fn with_engine<T>(f: impl FnOnce(&mut Engine) -> Result<T, String>) -> Result<T, String> {
    ENGINE.with_borrow_mut(|slot| f(slot.as_mut().ok_or("Voice session is closed")?))
}

fn result<T>(env: &mut JNIEnv, value: Result<T, String>, fallback: T) -> T {
    value.unwrap_or_else(|error| {
        let _ = env.throw_new("java/lang/IllegalStateException", error);
        fallback
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_airdesk_vr_VoiceNative_open(
    mut env: JNIEnv,
    _: JObject,
    dir: JString,
    language: JString,
) {
    let opened = ENGINE.with_borrow_mut(|slot| -> Result<(), String> {
        if slot.is_some() {
            return Err("Voice session already open".into());
        }
        let dir: String = env.get_string(&dir).map_err(|e| e.to_string())?.into();
        let language: String = env.get_string(&language).map_err(|e| e.to_string())?.into();
        *slot = Some(Engine::open(Path::new(&dir), &language)?);
        Ok(())
    });
    result(&mut env, opened, ());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_airdesk_vr_VoiceNative_feed(
    mut env: JNIEnv,
    _: JObject,
    pcm: JShortArray,
) -> jint {
    let mut frame = [0; FRAME];
    let event = env
        .get_short_array_region(&pcm, 0, &mut frame)
        .map_err(|e| e.to_string())
        .and_then(|_| with_engine(|engine| Ok(engine.push(&frame) as jint)));
    result(&mut env, event, 0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_airdesk_vr_VoiceNative_finish(
    mut env: JNIEnv,
    _: JObject,
    wake: jboolean,
) -> jstring {
    let text = with_engine(|engine| engine.finish(wake != 0))
        .and_then(|text| env.new_string(text).map_err(|e| e.to_string()));
    result(&mut env, text.map(JString::into_raw), ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_airdesk_vr_VoiceNative_reset(mut env: JNIEnv, _: JObject) {
    let reset = with_engine(|engine| Ok(engine.reset()));
    result(&mut env, reset, ());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_airdesk_vr_VoiceNative_close(_: JNIEnv, _: JObject) {
    ENGINE.with_borrow_mut(|slot| *slot = None);
}
