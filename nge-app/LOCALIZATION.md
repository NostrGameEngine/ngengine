# Application localization

An NGE app can opt in by packaging UTF-8 properties catalogs as assets.
The defaults are `i18n/en.properties`, with both the base and selected language
set to `en`. An app can override the settings in `ngeapp.json`:

```json
{
    "BaseLanguage": "en",
    "Language": "it",
    "LocalizationPath": "i18n"
}
```

The selected catalog overlays the base by key. If both language codes match,
the asset is read just once. A missing catalog is optional; a missing key
returns its own name, or a supplied fallback. Language filenames use
lowercase, hyphen-separated codes.

```java
String title = app.getLocalization().get("menu.title");
String delivery = app.getLocalization().format("delivery.ready", itemName);
```

Templates accept positional tokens such as `{0}`. Plain text and inserted
values are literal, including apostrophes. To reload on the application thread
after changing the settings, call `app.reloadLocalization()`, then refresh
any displayed text. The API does not change the JVM locale or discover
classpath resource bundles.

## Localized audio

A message can carry a separate, optional audio reference. A message without
one remains silent, and a direct asset path is used as-is if available.
Prefix a localization key with `@` to look up an audio asset path, for example:

```properties
# i18n/it.properties
delivery.ready.audio=sounds/voice/it/delivery-ready.ogg
# i18n/en.properties
delivery.ready.audio=sounds/voice/en/delivery-ready.ogg
```

```java
String clip = app.getLocalization().resolveAudio("@delivery.ready.audio",
    path -> assets.locateAsset(new AssetKey<>(path)) != null);
```

If the selected catalog has no audio path or its asset is missing, the lookup
tries the English catalog. If neither asset exists, it returns `null`.
Unlike text, audio falls back to English even when the app has a different
base language. The application still controls playback and volume.
