package com.itoolverse.sabsorted.ui.appicon

/**
 * The app icons to choose from. [aliasName] is its `activity-alias` in the manifest.
 * Never rename or remove one, or move the default: a person who chose an icon would be left with none.
 */
enum class AppIcon(
    val aliasName: String,
) {
    BLUE(".icon.BlueIcon"),
    MINT(".icon.MintIcon"),
    IRIS(".icon.IrisIcon"),
    ROSE(".icon.RoseIcon"),
    AMBER(".icon.AmberIcon"),
}
