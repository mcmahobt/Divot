# Golf Swing Analyzer (Android)
Phone app that imports or films a golf swing, tracks body and clubhead,
shows it in rotatable 3D, and reviews it against pro data.
Status (2026-12-28, details in BUILD_SEQUENCE.md): step 1 signed off
2026-12-27, step 3 (3D cleanup) signed off 2026-12-28, step 4 done for
irons. Step 2 (hands-free recording) built, not yet tested with real swings.
Next: step 5, review against pro data. Not done from step 1: putt/chip
detection, a list of saved swings, deleting the original video.
App is portrait-only for now (landscape squeezed the frame off screen).

## Repo
- Home: my fork github.com/mcmahobt/Divot. Remote "upstream" is my friend's
  original, rbisecke/Divot.
- Divot is my friend's iPhone app (Swift, all rights reserved). He has
  given me explicit permission to use his repo (2026-12-27). Never change
  their files. The Android app lives only in android/, written fresh in
  Kotlin. Divot is a reference for ideas, not code to copy or port. The root
  CLAUDE.md is my friend's iOS notes and does not apply to android/.
- The fork is public. Never commit real swing video or personal data.
  Real clips stay outside the repo.
- Commits use my GitHub username and GitHub no-reply email (set per repo).
- Ask before pushing to GitHub.

## Working with me
- I'm not an app developer. Give click-by-click steps, one stage at a time.
- Do what you can yourself: installs, builds, pushing to the phone, logs.
  Ask before large installs or system changes.
- Be concise. No em dashes. Say when something is untested or a guess.
- Keep android/BUILD_SEQUENCE.md current. Every time a step in it is
  finished, tell me which one and where we stand overall.
- Phone: Galaxy S22 Ultra (SM-S908U, Android 16, One UI 8). Connected by
  wireless debugging; the port changes after a restart or Wi-Fi change.
  PC: Windows 11, for building only.

## Decided (ask before changing)
1. One camera view: down the line.
2. All processing on the phone. No PC, server or cloud.
3. Driver, woods/hybrids, irons, wedges, putting.
4. Skeleton overlay, body outline scaled from height/weight/sex, clubhead
   path, frame-by-frame review, rotatable 3D view (accurate and fast).
   (2026-12-30, my call: 3D and Split taken off the review screen; the
   raw 3D stays under "Whole clip and tools".)
5. I never time slow motion to my swing. Import regular Samsung Slow motion
   clips, not Super slow-mo. The app finds each swing itself.
6. After rendering a swing, prompt to save. If declined, delete it.
7. Detailed review of clubhead path and biomechanics against pro data.

## Proposed design (improve if testing says so, and tell me why)
- Kotlin, Jetpack Compose, MediaPipe Pose Landmarker. Compare full vs heavy
  models on the phone. Keep the 3D step swappable for a golf-trained model.
- Clubhead: small on-device detector plus a tracker for missed frames.
  I may sell the app one day: use only permissively licensed parts
  (Apache 2.0, MIT, BSD). No AGPL/GPL (so no Ultralytics YOLO) and no
  non-commercial data or models.
  Reference: arxiv.org/pdf/2611.11515 (about 700 labelled frames).
- Video: use real frame timestamps. Handle true 240 fps files and files
  stretched to 30 fps. At 60 fps or below, hide full-swing club path or
  mark it as an estimate.
- Finding swings: coarse scan, then a full pass. Pattern: settled address,
  hands high, fast drop, hands high. Keep about 1 s either side. Support
  several swings per clip. Putts and chips need their own detection.
  Always offer a manual "mark swing here".
- 3D cleanup: height sets scale, fixed limb lengths, both hands on the grip,
  known club length, planted feet, joint limits, light smoothing.
  Fade limbs the app is guessing at.
- Score from the video, not the 3D view. OK to score: club path, plane,
  over-the-top, posture, early extension, tempo, putting path.
  Don't score: weight shift, sway, shaft lean, ball position.
- Storage: temporary until I choose. Save keeps trimmed clip, tracking data
  and club. After all swings are reviewed, offer to delete the original
  through Android's own prompt. Include "Discard all the rest".

## Pro comparison
- Compare to a pro range for the same club type and view, not one ideal.
- Build ranges by running pro swings through this same pipeline.
- Candidate: github.com/wmcnally/golfdb (1,400 pro swings). Use only
  down-the-line clips. Check the license and video rights first.
  (Checked 2026-12-29: not usable, see Findings.)
- Changed 2026-12-31 (user: "it can use copyrighted material - i dont
  plan to sell this"): pro data may come from copyrighted or
  non-commercial sources (GolfDB, YouTube pro clips, paywalled papers).
  Pro clips and per-swing pro data stay outside the public repo; only
  ranges and their sources go in. The code and model licence rule above
  is unchanged unless I say so.
  Putting needs another source.
- Never invent pro numbers. With no sourced range, show my number alone.
- Each finding: measurement, pro range, confidence, why it matters, one fix.
  Lead with the one or two biggest issues.

## Build order
1. Import, find swings, skeleton, scrubber, rough 3D, Save/Discard.
   Record the measurements the review will need.
2. Hands-free recording: 5 s rolling buffer, impact sound trigger, confirmed
   by body motion. Test Samsung's frame rate limit for other apps first.
3. 3D cleanup and scaled mannequin. Then ask me if it's good enough.
4. Clubhead path, irons first.
5. Review against pro data, irons first.
6. Other clubs, then putting.

Step 1 is done when, on my phone: a real 240 fps clip imports with correct
timing, swings are found without help, the skeleton holds through the
downswing, 3D rotates smoothly, Discard really deletes, and time per swing
is measured (target under 30 s, a guess).

## Build and test notes
- Build: set JAVA_HOME to Android Studio's jbr, then
  android/gradlew.bat -p android assembleDebug. Install with adb.
- Versions: AGP 9.4.1 (built-in Kotlin), Kotlin 2.5.0, Gradle 9.8.1,
  Compose BOM 2026.12.00 (needs compileSdk 37.2). minSdk 29, targetSdk 36.
- GitHub test builds (2026-12-31, user's choice: private): private repo
  github.com/mcmahobt/divot-builds (local clone in the workspace folder
  divot-builds, outside Divot/). Its workflow "Build test app" checks out
  this fork, downloads the clubhead model from its private release
  "models", signs with the PC's debug key (secret DEBUG_KEYSTORE_B64, so
  builds install over the PC-installed app and keep saved swings) and
  publishes release build-<commit count>-<sha> with the APK. After each
  approved push: gh workflow run build.yml -R mcmahobt/divot-builds -f
  ref=main. A new clubhead model must be added to the "models" release.
  versionCode = git commit count (app/build.gradle.kts), so newer commits
  install as updates. Phone: newest release, signed in to GitHub, tap the
  APK (or Obtainium with a token). I cannot see the phone remotely; the
  user reports what they see. Build 42 (from GitHub) installed over the
  PC-built app with adb install -r (version 1 to 42) and kept the saved
  swing (2026-12-31). Not yet installed through the phone's browser.
- Logcat tag SwingTiming prints each imported clip's timing report.
- Before reading the phone's screen (uiautomator) or sending taps over adb,
  check the app is in front (dumpsys window | grep mCurrentFocus): the
  phone may be in use. No screenshots of the phone.
- Quick test without tapping the picker: copy a clip into the app's own
  Android/data/<package>/files folder and start MainActivity with a VIEW
  intent and a file:// URI. If adb creates that folder, chmod 755 the folder
  and 644 the file, or the app cannot read it. Remove it afterwards.
- Short test clip (2026-12-29): phone Movies/Divot/divot_test_7iron.mp4,
  7-iron swing 2 cut to 2.85 s and re-timed to true 240 fps (ffmpeg
  -itsscale 0.125, stream copy, no audio): 685 frames, gaps 4.1 to 4.2 ms,
  34 MB. Under 1,500 frames, so the app tracks every frame without the
  coarse scan. On the phone: open to "Track body" about 5 s, Track body to
  review ready 54 s at first; 19 s after the speed-ups (2026-12-29, see
  "Speed-ups"). Real swing video: never in the repo.
- Video import uses the system photo picker for now. Its URIs cannot be
  passed to MediaStore.createDeleteRequest, so the "delete original" feature
  will need a different way to pick (untested).

## Findings
- Test clip 1 (Snapchat, 2020, older phone): 496 x 960, 252 frames,
  29.76 fps from timestamps but the container claims 30.0. Gaps 18.9 to
  53.4 ms. One full swing, then a second setup with no swing. The app's
  timestamps match ffprobe exactly.
- Pose on test clip 1, CPU, S22 Ultra: Full 25 ms/frame (7.8 s for 252
  frames), Heavy 46 ms/frame (13.5 s). Both found the body in all frames.
  Heavy looked closer at impact (eyeballed, not measured). Decoding all
  frames took about 1.2 s. At 240 fps, a whole 8 s clip would be roughly
  1,900 frames, so to meet the 30 s target only track about 1 s either side
  of each swing (estimate). GPU delegate not tried yet.
- Swing finder (swing/SwingFinder.kt) uses hand height in torso lengths
  above the hips. Test clip 1: finds exactly one swing (address 0.39 s,
  top 0.92, impact 1.40, finish 1.70) and ignores the second setup.
  Thresholds are first guesses tuned on this one clip; logcat prints the
  hand-height trace every 100 ms for tuning on new clips.
- Save/Discard (storage/SwingStore.kt): each found swing is written to
  cache/pending/swing_N (trimmed clip.mp4 copied without re-encoding, from
  the keyframe before the start, plus swing.json with events and pose per
  frame). Save moves it to files/swings/<time>_swing_N and adds the club.
  Discard deletes the folder and checks it is gone. Opening another clip or
  restarting the app deletes undecided swings. Verified on the phone with
  run-as: discarded folders gone, saved clip valid (2.7 s, 81 frames, audio).
  Test clip 1: about 1.4 MB clip + 116 KB data per swing; writing it took
  about 0.1 s; time per swing 7.0 to 7.5 s (whole-clip tracking).
- Rough 3D (ui/Pose3DView.kt): Compose Canvas, MediaPipe world landmarks
  as-is (no cleanup yet), hands path through the selected swing, floor grid
  at foot level. User asked: rotate only around the golfer at a fixed,
  slightly raised height (no overhead tilt). Drag sideways turns, pinch
  zooms, double-tap returns to the camera view. S22: draws in 1 to 2 ms;
  while turning, median 15 ms per screen frame, 2 to 3% janky.
- Measurements (swing/Measurements.kt), from 2D video landmarks only:
  backswing/downswing time and tempo ratio, spine tilt at address, knee bend
  at address, spine tilt change to impact, hips toward ball (early
  extension), hands outside on the way down (body-only over-the-top
  stand-in until clubhead tracking), hands height at top. Distances are %
  of torso length until height is known. Facing direction from toes vs
  heels. Each has a confidence from landmark visibility (tempo: frame rate).
  No pro ranges shown. Test clip 1: tempo 0.54/0.47 s (1.1:1), spine tilt
  32 deg, knee bend 37 deg, tilt change -3.8 deg, hips toward ball 17%,
  hands outside 14% (low confidence). Not yet checked by hand on a frame.
- Step 2, camera speed (camera/CameraProbe.kt, "Camera" button): what the
  S22 offers third-party apps via Camera2. Normal video: 30 fps max at 720p,
  1080p and 4K (no 60 fps). Constrained high-speed mode: 120 and 240 fps at
  1920x1080 and 1280x720 (1920x824 up to 120), on back cameras 0 (main) and
  2 (ultra-wide) and the front cameras. Test recording (camera/
  TestRecorder.kt) at 240 fps 1920x1080, dim living room: 1123 frames in
  4.68 s, every gap 4.14 to 4.18 ms (true 240.0 fps, no dropped frames),
  H.264 about 59 Mbit/s (34 MB for 4.7 s), rotation tag 90 so it plays
  upright. ffprobe agrees. Picture usable but dark and grainy indoors.
  Recording started about 0.3 s after the tap. Test files go to
  Android/data/<package>/files/camera_test. Launch from adb with
  --ez camera_test true.
- Hands-free (camera/HandsFreeSession.kt, "Record" button): 240 fps
  1080p rolling buffer in memory (7 s, MediaCodec, 1 s keyframes), impact
  sound via AudioRecord (UNPROCESSED source if offered; trigger: peak > 0.15
  and > 6x background, 3 s cooldown), body check from PixelCopy of the
  preview about 10 times a second (Full model; swing = hands >= 0.7 torso
  above hips in the 2.5 s before, <= 0.5 near impact). Saves 3.5 s before
  to 1.5 s after impact into Android/data/<package>/files/captured.
  First run on the phone: encoder c2.qti.avc.encoder accepts 240 fps with
  operating rate; camera frame times use the monotonic clock (System.
  nanoTime); mic source falls back to voice recognition (UNPROCESSED not
  offered); sound timestamp 4 ms after the event; saved clip valid at 240
  fps; app memory about 240 MB. The mic's start-up pop triggered a false
  save, so the first 1.5 s is now ignored, and a clip is now saved only
  when the body check confirms a swing (or the testing switch is on).
  The picture was black that run (phone likely lying flat), so the body
  check and real impact sounds are still untested.
  Second run (claps, no real swings yet): sounds 0.2 to 1.0 peak, 20x to
  390x background, timed 8 to 18 ms after the event. Saved clips were
  badly out of focus, so the body check never saw a body; AF mode is now
  set to continuous video (unverified). Fixed: Start/Stop race that left
  a second mic listener running. Body check now logs a report every 30
  frames (copies, bodies found, brightness). Captured clips are not
  yet cleaned up after review. The earlier lost connection was the phone
  leaving home Wi-Fi, not a crash.
- Step 3 started (pose/Cleanup3D.kt, ui/Swing3D.kt): for the selected
  swing, two-way One Euro smoothing (time-based), fixed limb lengths
  (median over visible frames), hands pulled onto the grip (wrists within
  10 cm, elbows re-solved to keep arm lengths), feet held where they were
  at address, height from the "Your body" setting sets the scale (kept in
  app settings on the phone only). Joints moved more than 8 cm are faded.
  3D view has Raw / Cleaned / Body and a Full screen mode; Body draws a
  mannequin with limb widths from height, BMI and sex (widths are guesses).
  Test clip 1: 81 frames cleaned in 57 ms; height estimated from the
  skeleton 1.62 m (unchecked). Not done: joint limits, club length.
- Step 4 started. Paper in the brief (arXiv 2611.11515): YOLO11-L on a
  laptop (281 ms/frame on M2 GPU, no phone version), 700 labelled DTL
  frames, Kalman + RTS smoother bridging gaps up to 15 frames, raised
  clubhead found from about 62% to 86% of frames. No dataset or model
  released. Ultralytics YOLO is AGPL: not used (see licence rule).
  Labelling tool (club/ClubLabels.kt, ui/ClubLabelUi.kt): Video view,
  "Mark clubhead (for training)"; press, slide with a 4x magnifier, lift
  to save; Not visible, Undo, step 1/2/4/8. Saves labels.json plus a JPEG
  per labelled frame in Android/data/<package>/files/labels/<clip id>/.
  These are real swing pictures: keep them off GitHub.
- adb over Wi-Fi: if the IP:port connect is refused, `adb kill-server`
  then `adb devices` may reconnect by itself through mDNS
  (adb-R5CT32JGS4Z-...).
- Pose models are downloaded by the build into app/src/main/assets (gitignored).
  APK is arm64-only, about 99 MB.
- Real Samsung Slow motion clip (S22, range, 2026-12-27, irons and
  hybrids, about 2 min real time): 1920x1080 rot 90, 28,058 frames, 1.4 GB.
  Timestamps are STRETCHED to 30 fps (935.9 s playback); the file carries
  captureFps=240 (container says 30). Real time = file time x 30/240.
  Two odd gaps: 1.1 s after frame 0, and 300 ms (about 37 ms real) at
  823 s. The app does not yet rescale time, so tempo would be 8x wrong,
  and tracking all 28k frames would take about 12 min: needs the coarse
  scan. Original stays in the phone's DCIM/Camera.
  Range session clips (phone DCIM/Camera, all Slow motion, same format,
  no dropped frames except the gap after frame 0): 20261227_153352 mixed
  irons and hybrids (28,058 frames), _153917 7-iron x5 (26,177),
  _154235 9-iron about 5 (27,405), _155311 5-iron x5 (36,993).
  Golfer backlit by sky (body dark). Camera app closes itself when idle;
  reopening starts in Photo mode.
- Slow motion time fix (video/VideoInfo.kt): timeScale = timestampFps /
  captureFps when the capture tag is well above the timestamp rate (Samsung
  Slow motion: 1/8). realTimesUs is used for all analysis, display, pose
  timestamps and swing.json; frameTimesUs (file time) only for seeking,
  trimming and labels. 7-iron clip: 240.0 fps, 109.1 s real.
- Coarse scan (pose/ScanRun.kt, video/KeyframeReader.kt), used for clips
  over 20 s real and 1,500 frames. One hardware decoder (c2.qti.avc.decoder)
  via MediaCodec; MediaMetadataRetriever was about 8x slower (new decoder
  per call). Pass 1: keyframes only (about 7.5 a second real), 270x480,
  hands >= 0.7 torso above hips marks a candidate. Pass 2: 2.7 s around each
  candidate at 30 fps, SwingFinder keeps real swings. Pass 3: every frame
  from address - 0.5 s to finish + 0.5 s, 360x640. Saved clip still keeps
  1 s either side (frames outside pass 3 have no pose).
  7-iron clip, Full model: 11 candidates, 5 swings found (the 6 rejected
  ones are probably practice swings, not checked against the video).
  Pass 1 28 s, pass 2 57 s, pass 3 91 s (2,626 frames); whole clip 176 s,
  about 35 s per swing (target 30). Pose is now the biggest cost (about 30
  ms/frame on CPU); picture conversion in Kotlin about 12 ms/frame.
  Ideas: GPU delegate, fewer candidates in pass 1.
  Tempo, 5 swings: backswing 0.42 to 0.48 s, downswing 0.26 to 0.32 s,
  ratio 1.3 to 1.9 : 1. Ratios moved by up to 0.1 between runs at
  different picture sizes.
  GPU delegate (pose/PoseTracker.kt, CPU fallback): pose about 17 ms/frame
  vs 30 on CPU, but GPU start-up takes about 2.2 s, so the scan now uses
  one tracker per pass. Faster YUV conversion loop. Whole 7-iron clip
  141 s, 28 s per swing (under the 30 s target). Same 5 swings.
  Checked by eye (swing 2, joints drawn on frames with ffmpeg): address,
  top, impact (clubhead at ball) and finish all look right; body found in
  all 67 downswing frames, wrist visibility min 0.55. Step 1 signed off.
  Hands-free body check now also runs on the GPU (untested there).
  Other range clips: 9-iron 5 swings in 151 s, 5-iron 6 swings in 183 s
  (golfer said 5; one has finish only 0.18 s after impact, conf 0.87),
  mixed 4 swings in 129 s (true count unknown). All 4 clips: 20 swings,
  604 s, about 30 s per swing. Tempo ratios 1.3 to 2.0 : 1.
- Clubhead labels by script (PC, scratch folder only, never the repo):
  pull each pending swing (clip.mp4 + swing.json) from the phone; per sampled
  frame (every 8th, every 4th top to impact) take motion vs frames 2 before
  and after, mask the body with thick limb lines, keep motion 0.35 to 2.6
  torso lengths from the hands, pick the main direction (3 deg histogram)
  and the farthest 5% of points. Checked every frame by eye on contact
  sheets: about 90% right. Misses: takeaway (picks the leg), downswing
  blur behind the back, just after impact (club behind the legs).
  19 swings (one 5-iron swing dropped: a bystander walked in):
  1,109 frames, 968 OK, 31 moved by hand, 52 not visible, 58 clicked by the
  golfer in a local review page (all visible). Total 1,057 with clubhead.
  Labels use clip frame numbers, not the
  app's source frame numbers, so the app's marking screen won't show them.
- Clubhead model v1 (PC, PyTorch CPU, from scratch, no pretrained weights,
  2026-12-27): input 192x192 RGB crop centered on the hands (pose), side
  5.6 torso lengths, values /255 - 0.5, NCHW. Outputs: heat 48x48 logits
  (sigmoid; cell = 4 px, center at 4c+1.5) and vis logit. About 430k
  parameters, ONNX 1.7 MB (opset 17), 4 ms per crop on the PC CPU.
  Trained 150 passes (29 min) on 933 crops from 16 swings; tested on 3
  held-out swings (7-iron, 9-iron, hybrid, 176 crops): median error 1.3
  crop px (about 6 px on the 1080x1920 picture), 90% within 3.3 crop px
  (about 16 px), visible/hidden right 99.4%. Caveat: one golfer, one day,
  one range, and most labels came from the auto-mark script, so this will
  be worse on new places and light.
  In the app (club/ClubDetector.kt, ONNX Runtime 1.32 Android, MIT): runs
  after pose on every pass-3 frame (and every frame of short clips), saved
  as "club" {x, y, vis, peak} per frame in swing.json, drawn as a pink ring
  and path in the Video view. Model asset club_v1.onnx is gitignored (*.onnx)
  until decided. APK grew 99 to 142 MB (ONNX Runtime; a smaller build
  exists, not tried). 7-iron clip on the phone, 2 threads: 17.5 ms/frame,
  2,626 frames in 46 s; whole clip 164.6 s vs 141 s before (about 33 s per
  swing, over the 30 s target). With 4 threads: 11.0 ms/frame, 28.9 s;
  whole clip 145.4 s (29 s per swing, under target), same 5 swings. Against
  the labels (1080x1920 px): training swings median 6.9 px, held-out swing
  6.6 px, 95 to 97% within 20 px, visible/hidden right on all 286. Path is
  jagged frame to frame: needs smoothing (tracker step).
- Clubhead tracker (club/ClubTrack.kt): Kalman, constant acceleration per
  axis (shared covariance), then RTS backward pass, per swing. Detection
  noise 6 px / heatmap peak (picture scaled to 1920 tall), jerk noise 1e13,
  x300 within 80 ms of impact. Detections over chi2 16 ignored; 3 in a row
  restart the track. Gaps up to 70 ms filled and marked est. Saved as
  "clubTrack" {x, y, est} per frame in swing.json; Video view draws it
  solid, filled parts dashed. Tuned on the 7-iron clip only. Phone matches
  the PC version within 0.2 px. Against labels: 6.9 px raw to 4.2 px
  (90% within 12 px); near impact 11 to 9 px; a 12-frame gap filled to
  about 6 px. 68 frames filled over 5 swings (club behind the legs after
  impact, 11 to 13 frames each).
- Clubhead in 3D (club/ClubDepth.kt, 2026-12-28): offset from the hands in
  world metres. Left/right and up/down from the tracked 2D clubhead, scaled
  by a weak-perspective fit of body joints (fit error about 8 px). Shaft
  length = 2D hands-to-clubhead length at the settled address (7-iron clip:
  0.80 to 0.83 m; perspective makes later 2D lengths up to 1.08, so the max
  is not usable). Depth = what makes up that length; its sign comes from the
  down-the-line pattern (toward camera on takeaway, away at the top, toward
  coming down, away after impact, toward at the finish), flipping only where
  depth is near 0 (dynamic programming). A guess built on that pattern, not
  measured. Same sign pattern in all 5 swings. 3D view: orange = clubhead
  path (faint where filled), grey shaft and dot on the current frame, faint
  white = hands. Phone matches the PC version exactly; 10 to 27 ms per swing.
- Tracker fix (2026-12-28): a restart no longer links the backward pass or
  fills frames across it. Before, filled points near impact could land off
  the picture (x -458 or 1531 px) in 4 of 20 swings. Now none; 7-iron
  accuracy unchanged (4.2 px, near impact 9.2 px).
- Club measurements (swing/Measurements.kt, from the 2D video, down the
  line). Plane line = shaft at the settled address (ball through hands).
  clubPlaneAngle (deg from ground); clubPlaneBack / clubPlaneDown =
  clubhead distance from that line when the hands pass hip height going
  back / coming down (% torso, + = above/outside, - = under/inside);
  overTheTop = down minus back; clubPath = sideways speed across the plane
  line over the last 8.5 ms before impact vs clubhead speed 20 to 40 ms
  before (deg, + = in to out), LOW confidence: assumes the camera points
  down the target line (5 deg turn = about 5 deg error), not checked
  against a launch monitor. Perspective correction tried: about 0.3 deg,
  left out. Body-only "hands outside" now only when there is no clubhead.
  20 range swings: shaft angle 52 to 73 deg; going back -90 to +19 (mostly
  inside); over the top 4 to 67 (mostly 25 to 65: club comes down above
  where it went back); club path +3 to +12 deg in 16 swings, blank in 4
  (clubhead not tracked through impact). Checked by eye on one 7-iron swing
  (inside takeaway, down near the line). Phone matches PC within 0.1.
- Low frame rate (ClubTrack.MIN_FULL_FPS = 100, real fps from timestamps):
  Video view draws the whole club path dashed and faint with "Low frame
  rate (N fps): club path is an estimate"; 3D path faint with a note;
  swing.json "clubPathEstimate": true; club plane numbers LOW with a note;
  club path at impact not measured. Settled-address window now by time
  (170 to 12 ms before takeaway, was 40 frames). Test: one 7-iron swing
  re-encoded at 60 and 30 fps (every 4th/8th frame, so less blur than a
  real 60 fps camera): swing found, shaft angle 61.1 / 62.8 vs 61.9 at 240,
  over the top 43 / 47 vs 41. 240 fps numbers unchanged (within 1).
  Side finding: the trimmed clip the app saves loses Samsung's capture-fps
  tag, so reopening it alone reads as 30 fps (no swing found). Saved
  swings cannot be reopened yet; swing.json keeps timeScale.
- 3D body rework (pose/Cleanup3D.kt, 2026-12-28; user said the feet moved
  oddly). Found: after the old anchoring each raw foot still wandered 12 cm
  typical, 34 max, and foot length jumped 6 to 16 cm. MediaPipe world puts
  the hips at the origin every frame. Now: hips move left/right and
  up/down as the hips do in the video (picture scale from body joints,
  +-20 ms average); feet planted at address with Drillis and Contini
  proportions (foot 0.152 x height, ankle height 0.039 x height); floor and
  each ankle's distance set so both legs have the model's knee bend at
  address; per frame the hips shift a little (video weight 1 for x and y,
  0.3 toward/away from camera, trail leg weighted 3x as it is seen better)
  so both legs reach their feet with the model's knee bend (max 175 deg),
  +-25 ms average; legs re-solved with two-bone reach; trail heel lifts
  about the ball of the foot, at least as much as the video shows and more
  if the trail knee would bend past the model's. 7-iron swings 1 to 3,
  knee angles L/R vs model: address 155-168/162-168 (model 172-176/162-166),
  top 146-163/156-166 (145-156/168-170), impact 170-172/160-164
  (174-177/155-157). Finish trail knee 92 to 99 vs model 107 to 129: still
  too bent (open item). Hips move x -5..8, y -1..10, z -3..12 cm.
  Debug builds write cache/debug3d_swingN.json (cleaned joints) when the
  3D view opens; used to draw the body on the PC.
- 3D view extras: club trace coloured green (address) to orange (top) to
  red (finish); "Trace as it plays" chip draws the trails only up to the
  current frame; dashed target line through the ball (clubhead at
  address) with TARGET at the far end and CAMERA at the near end; shoes
  drawn heel to toe.
- 3D seen face-on (user, 2026-12-28: "not a normal body mechanic"): the body
  bent sideways, legs crossed, ball about 1 m behind the golfer. Causes: the
  pose model's depth (along the target line, not visible down the line) is
  poor: it slants both legs about 30 cm toward the target from the hips;
  the ball was taken at the swing finder's address, when the clubhead is
  already moving (it starts 180 to 250 ms before the hands); near impact a
  few pixels of 2D error make 30 to 40 cm of club depth error. Now
  (Cleanup3D.fromVideo, ClubDepth.forView): every joint's left/right and
  up/down from the picture (perspective, focal length guessed 0.8 x long
  side); depth per bone from its length where the bone points along the
  view, else the model's depth limited by the length; legs keep the model's
  gap between the ankles (30 to 46 cm on the 7-iron swings, about shoulder
  width) centred under the hips; knees between hip and ankle in depth;
  ankles planted where the video and stance put them. Ball = clubhead where
  it sat still (moved < 0.3% of the picture in 100 ms) before the takeaway;
  trace starts there; clubhead depth pulled to the ball at impact over
  +-50 ms (a guess, not measured). 3D view leaves room under the feet.
  Skeleton height 1.58 m vs the 1.83 m setting (scale 1.16).
  Same finding affected measurements: their settled-address window (170 to
  12 ms before address) overlapped the clubhead starting back (fixed
  2026-12-29, see "Published pro numbers").
- 3D second round (user, 2026-12-28: "weird kink in the backswing path, and
  the downswing body mechanics aren't right"; at impact the trail knee was
  bent hard with the heel fully up). Causes and fixes:
  Camera tilt: the range camera looks down about 17 to 24 deg (mat edges and
  feet agree), so in the picture the lead foot sits about 10 cm higher than
  the trail foot and forcing a level floor bent the legs. Now the tilt is
  measured from the feet before address and heights are levelled (heights
  only: turning the model's depth too tipped the spine 20 deg toward the
  target). Spine side tilt seen face-on now: address 14 to 17 deg away from
  the target, top 0, impact 16 to 18 (not checked against a real face-on
  video). Knees: legs now fit the knee bend the video shows (2D angle,
  +-25 ms), each hip moves up or down up to 8 cm for it; 7-iron and 9-iron
  swings within about 5 deg of the video at address, top and impact
  (exception: trail knee at the top shows 158 to 174 vs 172 to 179, and
  one 7-iron lead knee at address 160 vs 172). Heel lift only as much as the
  video shows (was raised further so the leg could reach; impact now 0 cm,
  finish 2 to 5 cm). Arms: model arm lengths were 10 to 30% shorter than
  the picture shows at address, lifting the hands and clubhead 5 to 8 cm;
  arms now use the longest length the video shows (90th percentile).
  Backswing kink: clubhead depth from shaft length jumps where the shaft is
  nearly side-on (20 to 30 cm in one frame); depth now averaged over +-15 ms.
  Club meets the ball at impact in all three directions over +-50 ms (was
  depth only; it passed about 10 cm above the ball). Ball depth checked on
  the picture: it sits just ahead of the trail foot on these swings.
  Known: 3D shaft length still varies 0.35 to 1.17 m (perspective, not new).
  Phone: cleanup 110 to 160 ms per swing (560 on the first), club 27 ms.
  User: "Looks good" (2026-12-28). Step 3 signed off.
- Pro data sources (2026-12-29, step 5 start). golfdb
  (github.com/wmcnally/golfdb): README says the repo is licensed Creative
  Commons Attribution-NonCommercial 4.0 (no commercial use); the repo has no
  licence file. The annotations (golfDB.mat/.pkl) are in that repo. Videos
  are not included: 1,400 swings cut from 580 YouTube videos, mostly PGA,
  LPGA and Champions Tour players; the paper (arXiv 1903.06528) says nothing
  about permission from the video owners. Sampled at 30 fps 720p, slow-motion
  native rates unknown. Fails the licence rule (non-commercial data, and
  video rights belong to the uploaders or tours). Not legal advice.
  CaddieSet (github.com/damilab/CaddieSet, CVPR workshop 2025): MIT licence
  (commercial use allowed), but 8 golfers of mixed skill (not pros), and it
  releases a table of joint-derived features and launch-monitor numbers, not
  video (833 down-the-line shots, 924 face-on). Not a pro range; possibly
  useful later for ball-flight links. Roboflow "SwingSegmentation" (CC BY
  4.0) is a segmentation set, not pro swings.
- Published pro numbers (2026-12-29). Tempo: Grober and Cholewicki, Yale
  (arXiv physics/0611291, 2006): accelerometers in the shaft (about 250 Hz),
  5-iron, 10 to 20 swings each; 12 playing professionals had backswing /
  downswing 2.5 to 3.5 (average near 3.0) and backswings clustered around
  0.7 to 0.8 s; teaching pros and good amateurs (13) and others (18) also
  averaged 3.0 but varied far more. Start = club starts moving, top = club
  changes direction. They also quote Tour Tempo (Novosel and Garrity 2004,
  30 fps video): most pros 24/8 frames, range 21/7 to 30/10. Posture:
  Kim et al. 2018 (J Sports Sci Med 17:589, 11 KPGA pros, 5-iron, Vicon):
  trunk flexion at address 41.5 deg, but trunk = C7 to the back of the
  pelvis, not shoulder to hip joints as in the app (app reads about 30), so
  not comparable; their knee table could not be read. (App now reads 34
  to 39 after the address frame fix of 2026-12-30.) Club path: USGA report
  R22-01 (launch conditions by skill level) blocked automated reading, and
  auto mode blocked opening it in the built-in browser. MyGolfSpy (tour
  tempo about 3.7 to 3.9 : 1) and Penn State's linear motion pages also
  blocked; not used.
  App changes: Measurements now times tempo from the clubhead (start = last
  frame it sat still for 100 ms, top = its slowest moment from 200 ms
  before to 120 ms after the hands' top), checked by eye on two 7-iron
  swings. The hands start back 180 to 320 ms after the clubhead, so tempo
  read 1.3 to 1.8 : 1 before; now 2.6 to 3.3 : 1 on 8 swings (7-iron and
  9-iron), backswing 0.69 to 0.75 s, downswing 0.22 to 0.27 s: inside the
  pro range. The settled address for the plane line is now the 160 ms
  before the clubhead starts back. That moved other numbers on these 8
  swings: shaft angle 53 to 56 deg (was 52 to 73), club path -0.9 to +2.1
  deg (was +3 to +12, still LOW confidence and unchecked), going back -24
  to -55, over the top 48 to 75. ProRanges.kt holds sourced ranges; Numbers
  shows them with source and inside/above/below for irons (or club not yet
  chosen). Phone (7-iron clip): same numbers as the PC, all 5 swings 2.55 to
  2.98 : 1, backswing 0.69 to 0.73 s; Numbers showed the range and source.
  Fixed after: 0.698 s shown as "0.70" said "below" 0.70 (now compares the
  shown number); not yet seen on screen.
- Reference swings (2026-12-29, swing/ReferenceRanges.kt, storage/SwingFile.kt):
  Keep card has "Save as reference (a strong player I filmed)...": golfer
  (name or initials), level (tour pro / club or teaching pro / amateur),
  handicap (optional) and a consent tick; Save stays off until the tick and
  a name are given. swing.json gets "reference" {golfer, level, handicap,
  consent, consentConfirmedAt}, on the phone only. Ranges: every saved
  reference swing with consent is measured again with today's Measurements
  (so ranges follow changes in how the app measures), one value per golfer
  (median of their swings), range = 10th to 90th percentile of golfers, only
  with 5 or more golfers per club type; LOW-confidence values left out
  except club path. Rebuilt at app start and after each reference save.
  Numbers shows "Reference swings (club): N golfers, M swings" and the range
  labelled with how many golfers, their levels and swings (never names),
  next to any published range. PC test (ReferenceRangesTest, 8 of the
  user's swings as 8 pretend golfers): per-swing numbers match the phone;
  e.g. tempo 2.72 to 3.07, shaft angle 54.7 to 55.9 deg. Phone: Numbers
  showed "Reference swings (Iron): 0 golfers, 0 swings"; Save stayed off
  until the consent box was ticked; saved swing.json held the reference;
  set rebuilt in 271 ms (1 golfer); test swing deleted after. Start-up
  rebuild skips swings without "reference" before parsing (645 to 121 ms
  with 1 saved swing). Missing: removing one golfer's swings if they
  withdraw (needs the saved swings list).
  adb testing note: FilterChips are also checkable, so find the consent
  box by class android.widget.CheckBox; check the state after each tap.
- Review screen (ui/review, 2026-12-29), from the HTML mockups (kept
  outside the repo, they embed real video): dark theme (Pal.kt), header
  with swing arrows and a Save pill (opens the keep dialog), stage with
  Video / Split / 3D, video drawn by MediaPlayer into a TextureView
  (SEEK_CLOSEST when paused; playback speed = real speed / timeScale),
  overlay (VideoOverlay.kt) with clubhead trace green to orange to red,
  plane line through the ball and hands at address, Top/Impact marks,
  skeleton, shaft. Review3D.kt: shaded capsule body, floor, target line,
  swing plane, trace, DTL/Angle/Face-on. In 3D only, a clock moves the
  frame. ReviewData.kt builds everything per swing (short clip: 669
  frames in 766 ms). Old screen kept behind the menu ("Whole clip and
  tools") for marking, Mark swing here and the raw 3D. The blue plane
  line is the shaft line at address, a reference, not an ideal.
  Phone (short clip): jumps, frame steps, stop at the end and speeds
  1/8x, 1/2x, 1x all work in Split, Video and 3D; player reports the
  picture as 1080 x 1920 (upright). Look not yet checked by eye.
  adb testing note: PowerShell 5.1 reads .ps1 files without a BOM as ANSI,
  so text like "1×" in a script does not match; build it with [char].
  2026-12-30 (user): Split and 3D removed from the review; the film fills
  the stage. Review3D.kt deleted (in git history, commit 857e571), review
  data no longer runs the 3D cleanup, "Your body" left the review menu
  (only the 3D used it). Built and installed; not checked on screen yet.
- Import screen mockup v1 (2026-12-30, ui-mockups/import_v1.html outside
  the repo, no real pictures): home with Import and Record, clip check
  (real fps, slow motion fix, club picked up front, time estimate), finding
  swings in plain steps with time left, swings found list with tempo per
  swing and "Mark a swing by hand". Approved 2026-12-30 and built
  (ui/home/ImportFlow.kt): the app now opens on Home (Import, Record,
  tips, saved swings); opening a clip goes to the clip check (picture,
  real fps, length, size, late frames, slow motion note, low frame rate
  warning, club chips with Putter marked soon, time estimate from
  ScanRun.estimateMs); "Find swings" shows the steps, a ring with time
  left (from progress after 8%, the estimate before), and a clip strip
  with candidates and swings; then the swings found list (real trace
  thumbnail, tempo with the same pro range rule as the review cards,
  Saved / Discarded tags, Mark a swing by hand, Review swing N). Review has
  a back arrow to the list. Page (ScrubberViewModel.page) decides the
  screen; system Back goes Review > list > Home. The old screen is now
  "Frame-by-frame tools" (Home settings, the list's menu, the review menu).
  Full/Heavy choice and Your body moved to Home settings. Saving now also
  writes summary.json (club, times, tempo) for the home list; older saved
  swings get one made on first start. ScanRun reports ScanProgress (stage,
  candidates, swings, share done from typical cost per frame). Estimate
  and time left are guesses from the 7-iron clip's costs.
  Phone (short clip, 2026-12-30): clip check read right (240 fps, 34 MB,
  no dropped frames, Iron chosen, estimate 17 s); progress showed the
  steps, 1 swing found after pass 2, percent rising to 83%, time left
  from 20 s down to 6 s; then the list (1 swing found, tempo 2.9:1 Pro
  range, back 0.72 s, down 0.25 s, Review swing 1). That run took 32 s
  (pass 3 24 s vs 12 s before): the phone reported thermal status 2
  (moderate throttling) and uiautomator dumps ran every second, so not a
  clean timing. Short clips now show length as "2.9 s" (was "0:02").
  Second round (2026-12-30): fresh start opens on Home with the saved
  list; review back arrow returns to the list, system Back to Home;
  Cancel returns to the clip check and stays there (a cancelled run's
  late progress is now ignored). Long 7-iron clip: clip check showed
  SLOW-MO, 1:49 real, 1.3 GB, the slow motion note and "About 2 min 10 s";
  progress read "10 moments that look like a swing", then "5 real swings,
  5 moves skipped", "Swing 3 of 5"; list showed the same 5 swings as
  before (tempo 2.7 to 3.0, back 0.69 to 0.74 s), ready in 150 s. Timing
  with the phone warm (thermal 1 to 2): short clip 25.6 s through the new
  screens vs 23.4 s through the old tools screen right after (18 s on a
  cool phone earlier); long clip 146 s vs 124 s earlier. Heat seems to
  explain most of it; not re-timed cool. Time left lagged on the long
  clip (35 s shown, about 45 s real). Home list re-measures saved swings
  with today's Measurements (summary.json "v"; LOW confidence left out):
  the one old saved swing (test clip 1, 30 fps, old hands-based tempo
  1.1) now shows no tempo.
  adb testing note: an open menu shows as mCurrentFocus "Pop-Up Window";
  it is the app's own only if mFocusedApp is still the app.
- Findings on the swing screen (2026-12-30, from mockup v2, approved;
  ui-mockups/findings_v2.html outside the repo). swing/Findings.kt (PC
  tests in FindingsTest): cards for tempo, over the top, hips toward ball,
  spine tilt and shaft angle. Range = published pro range (guide ranges,
  like backswing time, are not used to judge) or, if none, the reference
  swings' range (5+ golfers). Judged on the shown, rounded number. Status:
  work on (outside), in range, no pro range (number and what it means
  only, no fix), low confidence (never judged). Up to 2 "work on" lead,
  ranked by distance outside / range width; the first opens by itself.
  Each has why it matters and one fix (common coaching drills, marked as
  untested by the app); fixes only for the side outside the range.
  Measurements.measureWithMarks also returns where each number was
  measured (ball, hands, clubhead at hip height both ways, hips and
  shoulders at address and impact) and a confidence reason per number.
  Tapping a card jumps the film to that moment, pauses, draws the finding
  (ui/review/FindingOverlay.kt) and opens the panel: recommendation first,
  then range bar and source, why, confidence and reason. Film starts zoomed
  to the swing (body and clubhead path); double-tap or pinch to zoom out.
  Key moments row removed; play bar is one row with a speed chip.
  Phone (short clip, 2026-12-30): all 5 cards jump to the right moment
  (tempo Top +0.72 s, over the top coming down +0.94, hips Impact +0.98,
  spine and shaft Address), panels read right, a second tap closes, play
  and All numbers work, no crashes. User looked at every card's drawing
  on the phone: "Looks right" (2026-12-30).
  Address frame fix (found in this test): spine tilt, knee bend, tilt
  change and hips toward ball were read on the swing finder's address,
  when the hands start moving: 180 to 320 ms after the clubhead starts
  back, already in the takeaway (checked on frames: at that frame the club
  is at hip height and the shoulders have turned). Now read where the
  clubhead starts back (hands' address if the clubhead was not seen).
  8 range swings: spine tilt 29 to 34 -> 34 to 39 deg (frames 137 ms
  before the start agree), knee bend +1 to +3, tilt change -0.5..-4.8 ->
  -4.5..-11.2, hips toward ball -0.3..-6.9 -> +1.9..+7.9 % torso; club
  plane numbers moved under 2 (torso length). Short clip: spine 37.1,
  hips +7.95, tilt change -9.2.
- Course test (2026-12-30, user): hands-free heard a tee shot but kept no
  clip; three people's driver swings in Samsung Slow motion (phone DCIM/
  Camera 20261230_112432, _112512, _114423; 5.7, 10.0 and 6.0 s real, one
  swing each, golfer about 30% of the picture height vs about 50% at the
  range, long waggles, held finishes) were not found right. Hands-free:
  saved nothing, logcat lost (phone restarted). First clip: "No swing
  found". Cause (checked on frames with the phone's tracking): at the top
  one wrist is hidden behind the head and the model puts it at the chest;
  the average of the wrists read the top as 0.62 to 0.79 torso lengths (true
  about 1.0), so it failed TOP_MIN 0.8 and MIN_DROP 1.0. Fixes
  (swing/SwingFinder.kt): hands = wrists weighted by visibility squared
  (SwingFinder.handsY, also used by the hands-free body check); MIN_DROP
  0.75 (user's irons drop about 1.45, this driver 0.9 to 1.0); impact = the
  bottom of the first drop (stops when the hands rise 0.3 above the lowest
  so far), not the lowest within 0.7 s. find() can list why each possible
  top was rejected. PC check (app/src/test SwingFinderCheck, set
  SWINGFIND_INPUT to a folder of debug_scan_*.json or swing.json files):
  first course clip now 1 swing at 30 fps and full rate (address 2.45, top
  2.89, impact 3.13 s, matches the frames); all 21 saved range swings still
  1 each at the same moments (5-iron swing 3, the doubtful one, kept).
  Debug builds now write cache/debug_scan_pass2_<first>.json and
  pass3_<first>.json (tracked body per frame) for this check. Hands-free
  now also writes files/handsfree_log.txt (last ~200 KB).
  Phone, new build: all 3 course clips 1 swing each (ready in 22 to 30 s).
  By eye on frames with the phone's tracking: clip 2 top 7.20, impact 7.49
  (head at the ball), finish 8.20 s; clip 3 top 3.04, impact 3.39 s. Tempo:
  clip 1 2.4:1 HIGH (clubhead timed); clips 2 and 3 1.3 and 1.4:1 LOW (the
  clubhead was not seen sitting still before the takeaway, so timed from
  the hands, which reads short; long waggle on clip 2). Clubhead model was
  trained on the user's irons at one range only. Long range clips re-run
  on the phone: 7-iron the same 5 swings at the same moments (10
  candidates, 5 skipped), 143 s; 5-iron the same 6 as before (13
  candidates, 7 skipped), 215 s. So the looser drop limit added no
  practice swings there. Not yet done: hands-free re-test with real swings.
  adb note: the phone dropped off Wi-Fi debugging several times this day;
  `adb mdns services` then shows the new port once it is back on.
- Review film fallback (2026-12-30): the review plays the opened clip
  itself, so when that file was gone (a test script deleted its copy) the
  user saw the tracking on a blank stage. Now (ui/review/ReviewData.kt
  FilmSource) each swing checks the original can be read; if not, it plays
  the swing's trimmed clip.mp4 (pending or saved folder) with times shifted
  by clipStartUs from swing.json, and the film says "Original video not
  found: playing the swing's own copy" (or that the film is missing).
  PC: a 5-iron trimmed clip's frames sit exactly at source time minus
  clipStartUs (video starts at 0, audio 0.13 s later). Phone (short clip,
  original deleted before review): note shown, frame steps and play to the
  finish worked, player prepared with no errors. A non-zero offset was only
  checked on the PC.
  Same day, user imported course clip 3 through the picker: the film went
  blank. Android's media service crashed (SIGSEGV in NuPlayer::Renderer::
  checkPlaybackRateSettingTimeUs, audio drain) while playing the clip's
  sound track at a set speed; the app then wrongly said "Video file not
  found". Now the trimmed clip is video only (saved swings no longer keep
  sound), the review always plays the swing's trimmed copy (the original
  only until the copy is written), and on MEDIA_ERROR_SERVER_DIED a new
  player is made (3 times at most) with a matching note. Phone, same clip:
  played at 1/8x, 1/4x and 1/2x with no player errors or media crash
  (offset 11.77 s, so the shifted timing works on the phone too).
  The clubhead model was wrong on that golfer (club drawn in the sky at
  the top, on the shoe at impact), so trace and club-timed numbers were
  wrong; body skeleton right.
- Clubhead model v2 (started 2026-12-30): the 3 course driver swings
  pulled from the phone, auto-marked (automark.py) and checked by eye on
  whole-width sheets: 154 OK, 13 moved, 17 not visible (club off the left
  edge of the picture on the takeaway, or behind the head at the top),
  8 too blurred to tell (just after impact; left out). 1,293 crops in all
  (1,224 with clubhead). v1 on these course swings: median error 21 to 67
  crop px (about 100 to 330 px on the picture; golfer about 30% of the
  picture), vs 1.3 on a range swing.
  Training (PC, same net and settings as v1, 150 passes, 34 min): test run
  holding out course clip 3's golfer plus 2 range swings: that golfer
  median 61.4 -> 2.2 crop px, within 16 px 22% -> 91%; held-out range
  swings 1.3 and 1.6 (v1 1.3 and 1.5). Final model trained on all 1,293
  crops (club_v2.onnx, kept in the workspace folder clubmodel_v2, not the
  repo; club_v1 removed from the APK). Phone, all 3 course clips: traces
  now follow the club (checked on frames at address, top, impact,
  finish). Tempo clip 1 2.4 HIGH -> 1.9 LOW (club hidden behind the head
  at the top, labelled hidden), clip 2 1.3 LOW -> 2.8 HIGH, clip 3 1.4 LOW
  -> 3.3 HIGH. Long 7-iron range clip on the phone (2026-12-31, build 42):
  same 5 swings at the same moments, ready in 126 s; tempo 2.8, 2.8, 3.7,
  3.0, 2.6 (was 2.9, 2.9, 3.0, 2.9, 2.7). Swing 3 changed: v2 sees the
  club dead still at address (v1 jittered 1 to 2 px a frame), so the "still
  for 100 ms" start moved from about 210 to 375 ms before the hands' address
  (backswing 0.74 -> 0.89 s). Checked on frames every 40 ms: the club is
  on the ball at -360 ms and has moved off it by -280 ms, so v2 is right and
  v1 was late on this swing. Other range clips not re-run. Still only 4
  golfers, one range, one course.
- One unbroken club trace (2026-12-31, user: "just continue the line
  tracing for the club. Don't try to break it up to account for body
  position"). Drawing only (ClubTrack.bridged, ReviewData.line): every hole
  in the track (club behind the body or head, off the picture, tracker
  restarts) is bridged by a cubic Hermite curve leaving each end at the
  club's direction and speed (capped at 1.5x the gap's straight length);
  bridged parts drawn like the rest. Dashed and faint now only for low frame
  rate clips. Also found: just after impact on all 3 course driver swings
  the track drifted onto something still (bushes) while the club was a
  blur, slowing to 1 to 2 px a frame, then restarted on the real club by the
  head; that made the hook in the user's screenshot. If the piece through
  impact ends within 300 ms, the part from where it fell below 35% of its
  impact speed is dropped and the curve goes from there to the real club.
  Checked on frames for the 3 course swings (PC port of the same code);
  measurements unchanged (they use the raw track). Not seen on the phone
  yet. The curve is a guess where the club was hidden.
- Impact at the ball and trace through the body (2026-12-31, user on course
  driver clip 2: "kinked" path across the body, impact position off).
  Impact was the hands' lowest point, 29 ms before the club reached the ball
  (checked on frames). Now ClubTrack.impactAtBall: the frame within 60 ms
  where the tracked clubhead is nearest the ball (settled address point),
  if within 5% of the picture; used by Measurements and the review. Kink:
  passing the white top, the model gave weak wrong guesses (peak 0.4, 0.08,
  50 to 110 px off); the drawn line now drops weak runs (peak < 0.5, up to
  8 frames) and bridges them. After impact the tracker rejected the fast
  club, filled, then sat on a bush: the stall drop now also starts at the
  first filled frame after impact. Drawing checked on frames (PC port).
  8 range swings: tempo 2.60-3.26 -> 2.48-3.03, club path -0.9..+2.1 ->
  +4..+7 (LOW, unchecked), others about the same. Not seen on the phone yet.
- Short clip load time, where it goes (Full model, GPU): total 51.6 s =
  decode 24.9 s (MediaMetadataRetriever, 36 ms/frame: short clips still
  use the old reader, not the fast MediaCodec one the coarse scan uses),
  pose 14.4 s (21 ms/frame), GPU start 2.3 s, clubhead model and the rest
  about 10 s. All 685 frames tracked; about 220 of them are more than
  0.2 s before the clubhead starts back or 0.3 s after the finish.
- Speed-ups (2026-12-29, pose/ScanRun.kt): every clip now goes through
  ScanRun (TrackRun and its slow MediaMetadataRetriever reader removed).
  Short clips skip pass 1 and check the whole clip at 30 fps in pass 2.
  Pass 3 tracks every frame from 0.6 s before the hands' address to 0.35 s
  after the finish (was 0.5 / 0.5; the clubhead starts back up to 0.32 s
  before the hands). One PoseTracker for passes 2 and 3 (pass 3 timestamps
  offset to keep rising). Clubhead model split into prepare (crop, on the
  tracking thread) and run (own thread, 3 input buffers); waited 0 s for it
  at the end. KeyframeReader queues every free input buffer so the decoder
  works ahead. Short clip with no swing found: whole clip tracked, as before.
  Review timeline now covers only the pass 3 frames; saved clip still keeps
  about 1 s either side. Short clip: 51.6 s to 18.0 s (pass 2 5.9 s incl.
  GPU start 2.2 s, pass 3 12.0 s for 526 frames). Long 7-iron clip: 145 s to
  124 s, same 5 swings at the same times.
- Tempo top made steadier (swing/Measurements.kt): the clubhead often
  pauses at the top, and its single slowest frame jumped 30 to 50 ms
  between near-equal lows, so the speed-up's small input change moved
  tempo on 7-iron swings 3 and 4 from 2.63 / 2.55 to 3.22 / 3.25. Top is
  now the middle of the slow stretch (frames within 30% of the slowest,
  next to it). Old vs new tracking of the same swings then agree within
  0.06 to 0.12 on tempo. 7-iron clip on the phone now: 2.89, 2.87, 3.00,
  2.90, 2.73 : 1, backswing 0.69 to 0.74 s, same as the PC. Reference set
  (8 swings): 2.60 to 3.26. Top moves up to about 25 ms from before; not
  re-checked by eye. Tempo is good to about +-0.1 in the ratio.
- PC check of the 3D (no phone needed): app/src/test Swing3DCheck runs the
  app's own Cleanup3D, ClubTrack and ClubDepth on pulled swing.json files
  (set GOLF3D_INPUT to their folder; skipped otherwise) and writes
  swing3d.json next to each. gradlew testDebugUnitTest --tests
  "*Swing3DCheck". Phone and PC output match exactly.

- GolfDB pro pilot (2026-12-31, irons). Pro clips, cut swings and per-swing
  results live in the workspace folder prodata/golfdb (never the repo).
  40 YouTube videos (yt-dlp), 77 down-the-line iron swings, 31 players (17
  men, 14 women, PGA/LPGA practice ranges). GolfDB frame numbers count a
  29.97 fps download: 26 of the 720p copies are 59.94 fps, so frames are
  mapped by time (scratch golfdb_cut.py); every swing checked by eye at
  address, top, impact and finish. Clips cropped to GolfDB's golfer box.
  Debug builds: adb ... --ez pro_batch true runs files/probatch/jobs.json
  (pose/ProBatch.kt: known events, swing finder skipped, same tracking and
  measurements; a new pose tracker per clip; adb must chmod 777 the folder,
  and the results need run-as chmod before adb can pull them). Phone: 77
  swings in 31 min; Android pauses it while another app is in front.
  PC: ProSwingsCheck (PRO_INPUT) re-measures with today's Measurements into
  measures.csv; ranges as for reference swings (player medians, 10th to
  90th percentile, LOW left out). Results, all players: spine tilt 28.7 to
  39.1 deg (77 swings, all HIGH; men 30.9 to 39.8; agrees with Zheng 2008
  men 35 +-4, women 32 +-4); shaft angle 46.7 to 55.9 (19 players; Kim 2018
  52.8 +-2.3); hips toward ball -5.9 to +14.2 % torso (23 players); spine
  tilt change -9.0 to +3.1; knee bend 16 to 35. Over the top: no range (all
  LOW below 100 fps, values -176 to +268: the clubhead model misses the club
  in the downswing on these clips). Clubhead at address was found above the
  hands in 15 of 77 swings (model locked onto a white visor or background,
  checked on 2), so their club plane numbers are dropped. In the app
  (ProRanges.kt, irons) rounded as the cards show them: spine tilt 29 to
  39, shaft angle 47 to 56, hips toward ball -5.9 to 14.2. Phone, short
  7-iron clip: all three cards "In pro range" with the GolfDB source.
  Over the top, research (2027-01-01, report in the workspace folder
  reports/, outside the repo): no published pro range uses the app's
  definition. Nearest: deWiz Transition (hand path, 3D: tour average 0,
  good players within about 1 in) and Sportsbox DTL club-hand averages
  (no spread). Of the 77 GolfDB iron swings, 36 are already slow motion
  (downswing about 30 file frames, so about 4x slow). Checked by eye on 8:
  the club is sharp at the top and halfway down, but the clubhead model
  puts it on a visor, in the sky or nowhere. So the model, not the frame
  rate, is what fails; a range needs a model trained on pro frames.
- Clubhead model v3 (2027-01-01): v2 crops plus 835 pro crops from 36 GolfDB
  iron swings (31 players), labelled by script and checked by eye (528 OK,
  208 moved, 99 not visible, 83 left out: blur, dark golfer, club toward the
  camera). 2,128 crops; same net and settings; 150 passes, 94 min on AC
  power (about 5 h on battery). Test run with 5 pros held out (147 crops):
  median 35.3 -> 2.4 crop px, within 16 px 33% -> 87%, visible/hidden right
  89 -> 92%. club_v3.onnx in the app (kept in the workspace folder
  clubmodel_v3, not the repo). The 77 pro swings re-run on the phone (24 min):
  the clubhead-at-address-above-hands failure went from 15 swings to 0;
  shaft angle now 77 swings, 45.4 to 56.0 (was 47.0 to 55.9 on 61). Over the
  top now 36 swings, 20 players, -30 to +32 (median 2; v2 -103 to +178),
  all LOW (below 100 fps). Checked by eye at hands hip height both ways
  (PC guess of the frames, not the app's exact ones): about half the 36
  look wrong, mostly going back (ring on the thigh, the hands or the ground
  while the club points up). So no over-the-top range yet. Not yet done:
  the app's own marks for those frames, and labels at hip height.
- Over-the-top moments moved (2027-01-01): club plane back/down are now read
  when the hands pass a third of the way from hip height to the lead
  shoulder (was hip height). At hip height a pro's club often points at the
  camera and hides behind the hands; at the lead shoulder it points up and
  leaves the cropped pro picture. Share of the 77 pro swings with the
  clubhead clear of the hands and in the picture (back/down): hips 49/45,
  1/3 58/63, 1/2 52/68, shoulder 32/65. v3 numbers at the new level: over
  the top on 50 swings, -52 to +35 (all LOW), not yet trusted.
  Model v4 labels: 770 clubhead guesses at those moments (crossing frame,
  +-2, +-4) checked by eye: 507 kept, 263 left out (dark golfers, blur,
  club hidden, wrong guesses). v4 = v3 crops + these (2,635 crops);
  training started, test run holds out all swings of 5 pros.
  v4 result: test run (5 pros held out) median 1.7 crop px, within 16 px
  90%, visible/hidden right 96.8% (v3 2.4 / 87% / 92%). Final model
  (club_v4.onnx, workspace folder clubmodel_v4) now in the app. 77 pro
  swings re-run on the phone (about 25 min): other numbers moved under 1.
  Over the top on 52 swings, 28 players, -49 to +31 % torso, median -14
  (all LOW, below 100 fps). Checked by eye on the app's own marks (sheets
  of 57 swings): about 85% of rings on the clubhead both ways (v3 about
  half). Wrong: ring on the thigh or hip coming down (3 swings), in the
  sky (2), on the background (1). Without those 6: 24 players, -45 to +30,
  median -19. Pros come down lower (shallower) than they went back at the
  same hand height.
  User's own swings re-measured at the new moments (PC, older v1/v2
  tracks, 15 swings: 7/9-iron reference set, 5-iron, mixed): over the top
  27 to 77, mostly 55 to 77, MEDIUM, so the card says "work on". But
  coming down they sit +27 to +56 (pros p10-p90 +10 to +86, median +36),
  inside the pro spread; going back they sit -49 to +23, mostly -14 to -31
  (pros -17 to +81, median +52). So the gap is an inside (low) takeaway,
  not the club coming down high, and the card's drill (downswing) may be
  the wrong fix. Pro back/down spreads are wide; all pro values LOW.
  So (user, 2027-01-01: "Yes, split it") the over-the-top card is now two
  cards, "Club going back" and "Club coming down" (Findings.kt, new moment
  GOING_BACK), each judged on its own GolfDB range (ProRanges.kt, irons,
  same 6 swings left out): going back -15 to 83 % torso (26 players, 51
  swings), coming down 13 to 82 (28 players, 66 swings). Fixes: under the
  line going back -> keep the clubhead outside the hands to shaft level;
  above coming down -> trail elbow drop; other sides no drill. Over the top
  is still measured (All numbers) but has no card or range. Found on the
  way: a ProRange with a note is treated as a guide and never judges, so
  the first over-the-top range (with a note) never reached the card.
  Phone (short 7-iron clip, 2027-01-01): both cards show with range and
  source, tapping jumps to Backswing +0.27 s / Downswing +0.84 s; going
  back -7 (in range), coming down +43 (in range). Card numbers now signed.
  Side finding: v4 changes this clip's tempo from 2.9 to 2.3 (backswing
  0.72 -> 0.63 s), so the tempo card now says "below pro range". Clubhead
  starts moving about 0.90 s; v4 track goes up and over the head (slow
  near 1.27 s) and is slowest again near 1.53 s. Checked on frames
  (2027-01-01): clubhead on the ball until about 0.90 s, then creeps back
  (moved clearly by 0.98); the 1.27 s slow point is not the top; the
  clubhead turns in the picture about 1.56 s and the shaft looks shortest
  (pointing away) about 1.58 s, lengthening again by 1.61; clubhead at the
  ball 1.800 to 1.808 s. App: start 0.907, top 1.540 (middle of the slow
  stretch 1.503 to 1.578), impact about 1.81. By eye the tempo is 2.5 to
  3.2 depending on the exact start and top; the app's 2.34 reads low
  because its top is 25 to 40 ms early. Tried: top = sharpest turn of the
  clubhead's direction within the slow stretch: this clip only 2.34 ->
  2.44, the user's other 16 swings moved -0.3 to +0.4 unchecked, pros
  barely (few frames). Undone. Tempo is good to about +-0.3, not +-0.1.
  Tops marked by eye (2027-01-01, scratch top_sheet.py, frames every 8 ms
  around the app's top, user's v2-era tracks): the real top (club stops
  going back, shaft shortest before it lengthens coming down) was 25 to
  50 ms after the app's top on all 5 checked (7-iron 1, 9-iron 3, 5-iron
  3, mixed 2, short clip). Second rule tried: farthest clubhead point
  along its direction 60 ms before the slow stretch. Moved tops -12 to
  +63 ms on 16 user swings (tempo +0.33 on average, up to 4.7), the short
  clip only +8 ms, and 15 of 77 pro swings up to 8.1. Undone too. Eye
  marks at 8 ms steps are themselves rough; a better truth set would be
  the user clicking the top frame in a review page.
- GolfDB driver ranges (2027-01-02, user: "go and build for drivers now").
  45 YouTube videos (yt-dlp, 720p, picked for most different players),
  131 down-the-line driver swings, 52 players (62 slow motion); every
  swing checked by eye at address, top, impact and finish (all right).
  Phone batch 131 swings in about 25 min (paused once when the phone
  locked). Ranges (player medians, 10th to 90th percentile, LOW left
  out): spine tilt 21.8 to 35.7 deg (52 players), shaft angle 37.7 to
  46.1 (49), hips toward ball -2.8 to 16.4 % torso (49), knee bend 15 to
  34, tilt change -13.4 to 0.9. In ProRanges.kt for Driver (rounded 22 to
  36, 38 to 46, -2.8 to 16.4). Not added: club going back / coming down
  (all LOW; checked 44 swings' marks by eye: the clubhead ring was off
  the driver head on about half, model trained mostly on irons), tempo
  (no published driver range; GolfDB tempo all LOW below 100 fps). A
  left-handed pro (GolfDB 241/242) got a mirrored plane line and right
  marks. Phone: course driver clip 3 found and measured as Driver in 18
  s; the cards were not read on screen (the phone was in use). Woods,
  wedges and putting still have no ranges.
- Wrong club track check (2027-01-01, user: a clearly wrong track "needs to
  be discarded and alerted"). club/ClubCheck.kt: a point is impossible if
  the clubhead is more than 1.6 x the address hands-to-clubhead length from
  the hands (perspective gives up to about 1.35 normally) or jumps more
  than 0.8 of it in one frame. 10 or more such points, or a run of 6, over
  the whole drawn trace (to 300 ms after the finish) = wrong track: trace
  hidden, the film says "Club tracking looked wrong on this swing", tempo
  and club plane numbers set LOW (not judged); body numbers still judged;
  a few impossible points only leave the drawing. Case: 5-iron range clip
  swing 3 (address 57.0 s), a person walks through after impact and the
  track followed them (38 points, runs to 13). PC (ClubCheckCheck,
  CLUBCHECK_INPUT): flags only that swing (in both the new and an older
  run) among 23 swings; good swings had 0 to 7 points, runs of 4 or less.
  Phone: same clip, only that swing flagged (25 points, run 7); the note
  on screen: user checked, "Looks right" (2027-01-01). Untested on other failures (club lost
  in bushes, course clips beyond the 3 drivers).
