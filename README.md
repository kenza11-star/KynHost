# KynHost

Extract this archive into the root of a private GitHub repository.
In Actions, run Build KynHost manually and choose the device ABI.
Use the ABI list displayed in the app or obtain it via
`adb shell getprop ro.product.cpu.abilist`. Support for POCO C71 has
not been confirmed. Choose a Docker-enabled runner with adequate disk,
RAM and time for native packages. Hosted runner capacity is unverified.
Docker runs on the builder only.

The workflow attempts a custom-prefix Termux bootstrap, packages native
executables inside the APK and builds the Android project. Artifacts
include the debug APK if successful and available build logs.
For persistent release signing, enable the release input and configure
KYN_KEYSTORE_BASE64, KYN_STORE_PASSWORD, KYN_KEY_PASSWORD and KYN_KEY_ALIAS
as repository secrets. Keep your own backup of the signing identity.

Import a trusted bot ZIP containing package.json. Use Instal dependensi
then Wake Up, which calls npm start. Each project keeps its directory
and home across a normal stop. Console output is in-memory and can
include sensitive output printed by your bot. Explicit WhatsApp link
status is separate from OS process status and is not yet exposed here.

See VERIFICATION.txt for the tested scope and unresolved items.

For a public GitHub bot, enter its root repository URL and use Impor dari
GitHub. The startup selector accepts an npm script already in package.json.
