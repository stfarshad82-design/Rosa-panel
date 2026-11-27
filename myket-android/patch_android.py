#!/usr/bin/env python3
import os
import re
import shutil

APP_PKG_PATH = "android/app/src/main/java/ir/rosavibe/panel"

def patch_root_gradle():
    path = "android/build.gradle"
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()
    if "jitpack.io" not in text:
        # Insert jitpack inside allprojects { repositories { ... } }
        pattern = r"(allprojects\s*\{\s*repositories\s*\{)"
        if re.search(pattern, text):
            text = re.sub(pattern, r"\1\n        maven { url 'https://jitpack.io' }", text, count=1)
        else:
            text += "\nallprojects {\n    repositories {\n        maven { url 'https://jitpack.io' }\n    }\n}\n"
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    print("Patched android/build.gradle (JitPack)")

def patch_settings_gradle():
    path = "android/settings.gradle"
    if not os.path.exists(path):
        return
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()
    if "dependencyResolutionManagement" in text and "jitpack.io" not in text:
        text = re.sub(r"(repositories\s*\{)", r"\1\n        maven { url 'https://jitpack.io' }", text, count=1)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        print("Patched android/settings.gradle (JitPack)")

def patch_app_gradle():
    path = "android/app/build.gradle"
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()

    if "marketApplicationId" not in text:
        placeholders = (
            '        manifestPlaceholders = [\n'
            '            marketApplicationId: "ir.mservices.market",\n'
            '            marketBindAddress: "ir.mservices.market.InAppBillingService.BIND",\n'
            '            marketPermission: "ir.mservices.market.BILLING"\n'
            '        ]\n'
        )
        m = re.search(r"defaultConfig\s*\{", text)
        if not m:
            raise RuntimeError("defaultConfig block not found in android/app/build.gradle")
        text = text[:m.end()] + "\n" + placeholders + text[m.end():]

    if "myket-billing-client" not in text:
        m = re.search(r"dependencies\s*\{", text)
        if not m:
            raise RuntimeError("dependencies block not found in android/app/build.gradle")
        dep = "    implementation 'com.github.myketstore:myket-billing-client:1.6'\n"
        text = text[:m.end()] + "\n" + dep + text[m.end():]

    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    print("Patched android/app/build.gradle (Myket SDK + manifestPlaceholders)")

def patch_manifest():
    path = "android/app/src/main/AndroidManifest.xml"
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()
    if "ir.mservices.market" not in text:
        queries_block = (
            "    <queries>\n"
            '        <package android:name="ir.mservices.market" />\n'
            "        <intent>\n"
            '            <action android:name="ir.mservices.market.InAppBillingService.BIND" />\n'
            "        </intent>\n"
            "    </queries>\n"
        )
        assert "</manifest>" in text, "</manifest> not found"
        text = text.replace("</manifest>", queries_block + "</manifest>", 1)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    print("Patched AndroidManifest.xml (<queries> for Android 11+)")

def patch_proguard():
    path = "android/app/proguard-rules.pro"
    if not os.path.exists(path):
        return
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()
    rule = "\n-keep class ir.myket.billingclient.** { *; }\n"
    if "ir.myket.billingclient" not in text:
        with open(path, "a", encoding="utf-8") as f:
            f.write(rule)
        print("Patched proguard-rules.pro")

def copy_plugin_and_patch_main_activity():
    os.makedirs(APP_PKG_PATH, exist_ok=True)
    shutil.copy("myket-android/MyketBillingPlugin.java", os.path.join(APP_PKG_PATH, "MyketBillingPlugin.java"))
    main_act = os.path.join(APP_PKG_PATH, "MainActivity.java")
    content = (
        "package ir.rosavibe.panel;\n\n"
        "import android.os.Bundle;\n"
        "import com.getcapacitor.BridgeActivity;\n\n"
        "public class MainActivity extends BridgeActivity {\n"
        "    @Override\n"
        "    public void onCreate(Bundle savedInstanceState) {\n"
        "        registerPlugin(MyketBillingPlugin.class);\n"
        "        super.onCreate(savedInstanceState);\n"
        "    }\n"
        "}\n"
    )
    with open(main_act, "w", encoding="utf-8") as f:
        f.write(content)
    print("Installed MyketBillingPlugin.java & registered in MainActivity.java")

if __name__ == "__main__":
    patch_root_gradle()
    patch_settings_gradle()
    patch_app_gradle()
    patch_manifest()
    patch_proguard()
    copy_plugin_and_patch_main_activity()
    print("Myket Android integration complete!")
