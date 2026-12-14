# M4 — Clean-install administrator acceptance procedure

Scope: FR-34, NFR-04, NFR-10. Use the integrated release, Java 21 and an actual desktop.
Never use personal credentials or the existing question database for this procedure.

## Isolated Windows PowerShell setup

From the extracted release directory, with TIGGER.jar and lib/ present:

```powershell
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ("tigger-admin-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $testRoot | Out-Null
$homeDir = Join-Path $testRoot "home"
$configDir = Join-Path $testRoot "config"
New-Item -ItemType Directory -Path $homeDir,$configDir | Out-Null
$jar = (Resolve-Path .\TIGGER.jar).Path
Push-Location $testRoot
try {
    & java "-Duser.home=$homeDir" "-Dtigger.dataDir=$configDir" -jar $jar
} finally {
    Pop-Location
}
```

The first launch must permit normal gameplay, but must not grant question management
access without an administrator configuration. Close it before setup.

For the packaged terminal setup, from a real system terminal:

```powershell
& java "-Duser.home=$homeDir" "-Dtigger.dataDir=$configDir" -cp $jar Model.AdminPasswordSetup
```

For the desktop setup, when the integrated release includes Controller.AdminSetupLauncher:

```powershell
& java "-Duser.home=$homeDir" "-Dtigger.dataDir=$configDir" -cp $jar Controller.AdminSetupLauncher
```

In Eclipse the desktop launcher may also be run as a Java Application, using the
same two VM arguments with temporary absolute paths. Do not put passwords in VM
arguments, source code, screenshots or the submission.

## Acceptance sequence

1. Start the game without admin.properties. Verify normal EASY gameplay and
   unavailable administrator access.
2. Run a setup tool and enter mismatching password/confirmation values.
   No configuration must be created. For the desktop prompt, cancel after the
   mismatch notification to check the file state.
3. Repeat with a matching, newly chosen test password. Verify admin.properties
   exists in the temporary config directory; it must contain hash, salt and
   iteration parameters, not the entered password.
4. Restart the game with the same isolated VM arguments and working directory.
   Verify incorrect password rejection and correct password acceptance.
   Open Question Management, then log out; verify access requires authentication again.
5. Record a SHA-256 hash of the temporary admin.properties with Get-FileHash.
   Run setup again with a different test password. Verify it rejects overwriting
   the configuration. Compare the file hash and verify the original password
   still works after restarting.
6. Repeat the setup acceptance sequence in a second fresh temporary directory
   for the other supported setup tool.
7. Close all test processes. Remove only the temporary directories created
   specifically for this test.

## Evidence

Record commit SHA, Java version, OS, tool tested, expected and actual outcomes.
Capture dialogs or status messages only after password fields have been cleared.
Run FirstRunAdminSetupTest and AdminAuthConfigTest in JUnit.

Status: procedure and automated coverage prepared. Desktop execution, mismatch
prompts, actual game navigation and release acceptance must still be recorded on
the integrated build; this document does not assert that these checks passed.
