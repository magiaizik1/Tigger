# TIGGER — Educational Ludo | Iteration 2

Software Engineering and Software Quality Assurance team project. TIGGER is a local, turn-based educational Ludo game for two to four players, built with Java and Swing.

## Technology and project structure

- Java 21 (JDK 21 for development; Java 21 or a compatible newer runtime for playing).
- Eclipse IDE with JUnit 5 (JUnit Jupiter, including parameterized tests).
- Swing graphical interface; no server or network connection is required to play.
- Standard Eclipse Java project; Maven and Gradle are not configured.

| Path | Purpose |
| --- | --- |
| `src/Controller/Main.java` | Application entry point (`Controller.Main`) and composition root |
| `src/Controller` | Game setup, game flow, event presentation and coordination |
| `src/Model` | Game state, boards, movement, dice, turns, questions and surprises |
| `src/View` | Swing screens, board and event views |
| `src/Model/questions.tsv` | Bundled UTF-8 question bank |
| `Test/Tests` | Unit, functional and component integration tests |
| `Test/SystemTests` | System-level game-flow and integration tests |
| `.classpath`, `.project`, `.settings` | Shared Eclipse project configuration |

Package and folder names are case-sensitive.

## Iteration 2 functionality

- Start a game with two to four players, non-empty names, unique colors and a chosen difficulty (EASY, MEDIUM or HARD).
- Four tokens per player, a difficulty-specific board and elapsed game time.
- Normal dice, Boost and UltraBoost; castle exit on a regular six, additional rolls, consecutive-six restrictions and skipped turns.
- Real movement, legal token selection, protected squares, capture, Double Block, arrows, home paths and individual-token finish.
- Educational questions with four options and difficulty-dependent movement effects.
- Six surprise effects, including opponent retreat, direct finish, return to castle, retreat, skipped turn and a special UltraBoost turn.
- Landing-event chains, input validation and question-bank recovery policies.

Iteration 2 includes individual-token finish. Player ranking, full game completion, history/CSV persistence and authenticated question administration are planned for Iteration 3. A listed feature is part of the implementation scope; its final verification status is recorded in the test and delivery reports for the submitted build.

## Architecture and design patterns

The project uses Model–View–Controller (MVC). Game rules belong to the Model, Controllers coordinate model actions and presentation, and Swing Views display game state and collect input.

| Pattern | Main participants |
| --- | --- |
| Factory Method | `BoardGenerator`, `BoardLayoutCreator` and the difficulty-specific creators |
| Template Method | `Dice`, `DiceRollProcedure`, `NormalDiceRoll`, `SpecialDiceRoll` |
| Strategy | `SurpriseService`, `SurpriseEffect` and the concrete surprise effects |
| Observer | `GameStatePublisher`, `GameStateListener`, `BoardView`, `GameView` |
| Singleton | `DefaultQuestionRepository`, injected through `QuestionRepository` |

## Run from Eclipse

1. Install JDK 21 and register it in Eclipse (`Window > Preferences > Java > Installed JREs`).
2. Clone the repository or extract the source ZIP. In Eclipse choose `File > Import > General > Existing Projects into Workspace` and select the project directory containing `.project`.
3. Confirm that the JRE System Library is `JavaSE-21`, compiler compliance is 21 and the JUnit 5 library resolves under Java Build Path. Do not add a second JUnit version.
4. Choose `Project > Clean` if needed, then open `src/Controller/Main.java` and select `Run As > Java Application`.
5. The TIGGER start screen should open. Choose a new game, configure the players and difficulty, and start playing.

## Play

Roll the available dice, then select a legal token. The current player, dice results, board and available actions are displayed. Follow the prompts for questions, surprises, opponent selection and special rolls. In EASY, the ordinary die is used; MEDIUM adds Boost and HARD adds UltraBoost. A special UltraBoost turn uses UltraBoost regardless of the current difficulty. The question bank is bundled with the application; no external question file is required for the default game.

## Run the automated tests

1. Confirm Java 21 and JUnit 5 are configured and the project builds without errors.
2. In Eclipse Package Explorer, right-click the `Test` source folder and select `Run As > JUnit Test`. If the Eclipse version does not offer that option for the whole source folder, run both packages `Tests` and `SystemTests` separately.
3. Inspect the JUnit view for Runs, Errors, Failures and Skipped. Record the results and the commit tested. Tests requiring a graphical environment must be run with a desktop available.
4. A deliberate listener exception in `GameStatePublisherTest.failingListenerDoesNotPreventOtherListenersFromReceivingUpdates()` may produce a WARNING and stack trace in the Console. This is expected; the JUnit result, not the console color, determines whether the test passed.

For the final build, target zero errors, zero failures and no unexplained skips in the applicable tests. Do not report disabled or unexecuted tests as passed.

## Export and run the standalone JAR

After merging all iteration changes and passing the final checks:

1. Run `Controller.Main` from Eclipse at least once to create a Java Application launch configuration.
2. Select `File > Export > Java > Runnable JAR file`, choose the launch configuration for `Controller.Main` and an output path such as `TIGGER.jar`. Verify that the exported archive contains `Model/questions.tsv` and that the manifest specifies `Main-Class: Controller.Main`. Since both source folders use `bin`, Eclipse may also package test classes; use the source-only build below to exclude them.
3. Open the JAR from outside Eclipse by double-clicking it, or use `java -jar TIGGER.jar` from a terminal. A compatible Java runtime and a graphical desktop are required.
4. Test the same final JAR on at least two computers, including question loading and a representative game. Record the Java versions and actual results in the delivery report.

### Alternative source-only JAR build (Windows PowerShell)

Run from the project root with JDK 21 available on PATH. This compiles only `src` and copies the bundled resource, excluding the JUnit test classes.

```powershell
$build = Join-Path $PWD 'build-jar'
if (Test-Path $build) { Remove-Item -Recurse -Force $build }
New-Item -ItemType Directory -Path $build | Out-Null
$sources = @(Get-ChildItem -Path src -Recurse -Filter '*.java' -File | ForEach-Object { $_.FullName })
& javac -encoding UTF-8 --release 21 -d $build $sources
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
Copy-Item src/Model/questions.tsv (Join-Path $build 'Model/questions.tsv')
& jar --create --file TIGGER.jar --main-class Controller.Main -C $build .
if ($LASTEXITCODE -ne 0) { throw 'JAR creation failed' }
& jar --list --file TIGGER.jar | Select-String '^Model/questions\.tsv$'
& java -jar TIGGER.jar
```

Do not commit temporary build output or workspace metadata. Include the final runnable JAR in the submission package as required by the assignment.

## Team workflow and delivery

- Work on the assigned branch; make focused commits and open a pull request for review.
- Merge only after approval and successful relevant checks. Synchronize dependent branches with the merged changes.
- Record the final commit, test results, known limitations and approved design decisions. Ensure the reports describe the same build as the submitted source and JAR.
- Prepare `iteration2_TIGGER.zip`, `iteration2_scrumReport_TIGGER`, `iteration2_report_TIGGER` and `iteration2_dp_TIGGER` according to the iteration plan and the course submission instructions.
