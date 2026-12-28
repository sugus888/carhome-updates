# Car Home

A personal, non-commercial car launcher for Android boxes, merged with a modified
[Open Headunit](https://github.com/andreknieriem/open-headunit) (based on commit `9604938`, version 4.2.2).
Not affiliated with Google, Honda or the Open Headunit project. No warranty: the speed limits, cameras and map may be
wrong, so the road signs and the car's own speedometer always come first.

- `Lancher/`: the launcher's screens, data and tools
- `OpenHeadunit/`: the modified receiver. Changed for Car Home: `carhome/`, `CarHomeReceiver.kt`, `App.kt`,
  `AapProjectionActivity.kt`, `AapService.kt` and the Gradle files

Build from `OpenHeadunit/` with `../Lancher/gradlew -p . :app:assembleGithubDebug`. The source of each release is at the tag of
the same name.

Licensed under the GNU AGPL v3, see `LICENSE`. Map and road data © OpenStreetMap contributors, ODbL.
