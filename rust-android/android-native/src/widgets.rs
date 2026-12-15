use jni::{
    errors::Result,
    objects::{JObject, JString, JValue},
    JNIEnv,
};

pub fn text(env: &mut JNIEnv, view: &JObject, method: &str, value: &str) -> Result<()> {
    let value = JObject::from(env.new_string(value)?);
    env.call_method(
        view,
        method,
        "(Ljava/lang/CharSequence;)V",
        &[JValue::Object(&value)],
    )?;
    Ok(())
}

pub fn flag(env: &mut JNIEnv, view: &JObject, method: &str, value: bool) -> Result<()> {
    env.call_method(view, method, "(Z)V", &[JValue::Bool(u8::from(value))])?;
    Ok(())
}

pub fn widget<'a>(env: &mut JNIEnv<'a>, activity: &JObject, class: &str) -> Result<JObject<'a>> {
    env.new_object(
        class,
        "(Landroid/content/Context;)V",
        &[JValue::Object(activity)],
    )
}

pub fn add(env: &mut JNIEnv, parent: &JObject, child: &JObject) -> Result<()> {
    env.call_method(
        parent,
        "addView",
        "(Landroid/view/View;)V",
        &[JValue::Object(child)],
    )?;
    Ok(())
}

pub fn weighted(
    env: &mut JNIEnv,
    parent: &JObject,
    child: &JObject,
    width: i32,
    height: i32,
) -> Result<()> {
    let params = env.new_object(
        "android/widget/LinearLayout$LayoutParams",
        "(IIF)V",
        &[JValue::Int(width), JValue::Int(height), JValue::Float(1.0)],
    )?;
    env.call_method(
        parent,
        "addView",
        "(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V",
        &[JValue::Object(child), JValue::Object(&params)],
    )?;
    Ok(())
}

pub fn linear<'a>(env: &mut JNIEnv<'a>, activity: &JObject, vertical: bool) -> Result<JObject<'a>> {
    let view = widget(env, activity, "android/widget/LinearLayout")?;
    env.call_method(
        &view,
        "setOrientation",
        "(I)V",
        &[JValue::Int(i32::from(vertical))],
    )?;
    Ok(view)
}

pub fn label<'a>(
    env: &mut JNIEnv<'a>,
    activity: &JObject,
    value: &str,
    size: f32,
) -> Result<JObject<'a>> {
    let view = widget(env, activity, "android/widget/TextView")?;
    text(env, &view, "setText", value)?;
    env.call_method(&view, "setTextSize", "(F)V", &[JValue::Float(size)])?;
    Ok(view)
}

pub fn button<'a>(
    env: &mut JNIEnv<'a>,
    activity: &JObject,
    value: &str,
    action: i32,
) -> Result<JObject<'a>> {
    let view = widget(env, activity, "android/widget/Button")?;
    text(env, &view, "setText", value)?;
    flag(env, &view, "setAllCaps", false)?;
    env.call_method(
        activity,
        "listen",
        "(Landroid/view/View;I)V",
        &[JValue::Object(&view), JValue::Int(action)],
    )?;
    Ok(view)
}

pub fn input<'a>(
    env: &mut JNIEnv<'a>,
    activity: &JObject,
    hint: &str,
    value: &str,
    kind: i32,
    limit: i32,
) -> Result<JObject<'a>> {
    let view = widget(env, activity, "android/widget/EditText")?;
    flag(env, &view, "setSaveEnabled", false)?;
    env.call_method(&view, "setInputType", "(I)V", &[JValue::Int(kind)])?;
    text(env, &view, "setHint", hint)?;
    let filters = env.new_object_array(1, "android/text/InputFilter", JObject::null())?;
    let filter = env.new_object(
        "android/text/InputFilter$LengthFilter",
        "(I)V",
        &[JValue::Int(limit)],
    )?;
    env.set_object_array_element(&filters, 0, filter)?;
    let filters = JObject::from(filters);
    env.call_method(
        &view,
        "setFilters",
        "([Landroid/text/InputFilter;)V",
        &[JValue::Object(&filters)],
    )?;
    text(env, &view, "setText", value)?;
    if kind == 129 {
        env.call_method(&view, "setImportantForAutofill", "(I)V", &[JValue::Int(2)])?;
    }
    Ok(view)
}

pub fn read(env: &mut JNIEnv, view: &JObject) -> Result<String> {
    let editable = env
        .call_method(view, "getText", "()Landroid/text/Editable;", &[])?
        .l()?;
    let string = env
        .call_method(editable, "toString", "()Ljava/lang/String;", &[])?
        .l()?;
    let value = env.get_string(&JString::from(string))?.into();
    Ok(value)
}

pub fn pad(env: &mut JNIEnv, activity: &JObject, view: &JObject, dp: i32) -> Result<()> {
    let px = env
        .call_method(activity, "dp", "(I)I", &[JValue::Int(dp)])?
        .i()?;
    env.call_method(view, "setPadding", "(IIII)V", &[JValue::Int(px); 4])?;
    Ok(())
}
