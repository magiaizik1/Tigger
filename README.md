# TIGGER

Software Engineering team project: an educational Ludo game for 2–4 players.

## Technology

- Java 21 (JDK 21)
- Eclipse IDE with JUnit 6 support
- JUnit 6 using the JUnit Jupiter API
- Swing for the planned graphical interface

The current project is a standard Eclipse Java project. Maven is not configured.

## Architecture

The project follows the Model–View–Controller architecture:

- `src/Model` — game data and model types.
- `src/View` — graphical interface components.
- `src/Controller` — coordination between the model and the views.
- `src/app/Main.java` — application entry point.
- `Test/Tests` — automated tests.

Package and folder names are case-sensitive.

## Current Implementation

- Eclipse project configured for Java 21.
- Application entry point that prints `TIGGER is running`.
- `PlayerColor`: `RED`, `GREEN`, `YELLOW`, `BLUE`.
- `TokenState`: `CASTLE`, `COMMON_PATH`, `HOME_PATH`, `FINISHED`.
- A JUnit smoke test that checks that the current entry point runs without throwing an exception.

The current version is a project foundation. A playable game and graphical screens are not implemented yet.

## Setup and Running

1. Install JDK 21 and register it in Eclipse under `Window > Preferences > Java > Installed JREs`.
2. Clone the repository and import it through `File > Import > General > Existing Projects into Workspace`.
3. Confirm that the project's JRE System Library is `JavaSE-21` and compiler compliance is `21`.
4. Open `src/app/Main.java` and select `Run As > Java Application`.

Expected console output:

```text
TIGGER is running
```

## Running Tests

1. Confirm that Eclipse resolves the project's JUnit 6 library.
2. Open `Test/Tests/ProjectSetupTest.java`.
3. Select `Run As > JUnit Test`, using JDK 21 as the runtime.

The current smoke test should complete with one passing test, zero failures and zero errors. It checks application startup only; it does not validate game rules.

If the JUnit 6 library cannot be resolved, use an Eclipse installation that supports JUnit 6. Agree any dependency version change with the team and commit the updated project configuration.

## Planned Iteration 1 Scope

- Opening and game setup screens for 2–4 players.
- Game initialization, four tokens per player and game timing.
- Board generation and special-square placement for each difficulty.
- Dice rolls, including Boost and UltraBoost where applicable.
- Basic turn management with simulated move availability.
- Automated tests and documented acceptance checks.

Full movement rules, captures, blocks and question/surprise effects are planned for later iterations according to the SDP.

## Team Workflow

- Follow the agreed task allocation and dependencies.
- Work on the branch assigned to the current task, with focused commits.
- Push progress to that branch.
- Open a pull request to `main` and request a teammate's review.
- Merge changes when they compile, relevant checks pass and review is complete.
- Update dependent branches with the required merged changes.

Commit source code, tests and shared project configuration. Generated files under `bin/`, compiled `.class` files and workspace `.metadata/` are excluded by `.gitignore`.

## Iteration Delivery

Before delivery, export a runnable JAR and verify it on more than one computer. Include the source code, runnable JAR and the reports, class diagram and question spreadsheet required by the assignment. The current snapshot does not include a runnable JAR.