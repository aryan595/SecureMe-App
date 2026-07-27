# Fix "Unresolved reference 'raw'" and Compilation Errors

The project fails to build because it references resources in a `raw` directory that does not exist, and it calls a commented-out function.

## User Review Required

> [!IMPORTANT]
> I will create placeholder files in `app/src/main/res/raw` to satisfy the compiler. You should replace these with your actual audio files (`iphone_ring.mp3` and `custom_siren.mp3`) for the app to function correctly at runtime.

## Proposed Changes

### Resources

#### [NEW] [raw directory](file:///D:/Android Project/SecureMe/app/src/main/res/raw)
Create the missing directory for audio resources.

#### [NEW] [iphone_ring.mp3](file:///D:/Android Project/SecureMe/app/src/main/res/raw/iphone_ring.mp3)
Placeholder audio file.

#### [NEW] [custom_siren.mp3](file:///D:/Android Project/SecureMe/app/src/main/res/raw/custom_siren.mp3)
Placeholder audio file.

### Codebase

#### [MODIFY] [MainActivity.kt](file:///D:/Android Project/SecureMe/app/src/main/java/com/pbl/secureme/MainActivity.kt)
- Uncomment the `toggleSiren` function so it can be called by the UI.
- Remove the placeholder comment in the package declaration.

## Verification Plan

### Automated Tests
- Run `./gradlew :app:compileDebugKotlin` to verify that the "Unresolved reference 'raw'" error is resolved.
