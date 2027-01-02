# Build sequence (Android)

Where we stand against the brief. Updated whenever a step is finished.
[x] done and checked on the phone, [~] built but not fully checked,
[ ] not started. "You" = a step only you can do.

Last updated: 2026-12-31. Step 5 in progress: pro iron ranges built
from GolfDB for spine tilt, shaft angle and hips toward ball, now in the
app's cards. Earlier: : tempo range sourced,
reference-swing marking done, new review screen built (film only since
2026-12-30), new import screens built from the approved mockup (checked on
the phone), findings on the swing screen built from the approved mockup v2
(checked on the phone, you signed off the drawings). Next: you film strong
players; meanwhile, opening saved swings.

## Step 1. Import, find swings, skeleton, scrubber, 3D, Save/Discard
- [x] Import a clip, real frame timestamps, frame scrubber
- [x] Samsung Slow motion read at true 240 fps (real time, not 8x slow)
- [x] Body tracking with skeleton overlay
- [x] Finds swings by itself in a long clip (7-iron clip: 5 of 5)
- [x] Finder tried on the other 3 range clips: 9-iron 5 (you said about 5),
      5-iron 6 (you said 5; one may be a warm-up), mixed 4 (not counted).
      All 4 clips: 20 swings, about 30 s per swing.
- [x] Skeleton holds through the downswing on a range clip (7-iron swing 2:
      body in 67 of 67 downswing frames, joints on the body by eye)
- [x] Swing moments (address, top, impact, finish) checked by eye on frames
      (one swing so far)
- [~] Other golfers (course, 2026-12-30, 3 driver clips, golfer about 30% of
      the picture): first clip's swing was missed (hidden wrist at the top,
      drop limit too strict); fixed. On the phone all 3 clips now give 1
      swing at the right moments (checked on frames); your 21 saved range
      swings still found on the PC. Tempo only reliable on clip 1 (clubhead
      not seen still on 2 and 3). Long range clips re-run: same swings as
      before (7-iron 5, 5-iron 6), no practice swings added
- [x] Manual "mark swing here"
- [x] Save/Discard with club choice, "Discard all the rest", Discard deletes
- [x] Rough 3D view that turns around the golfer
- [x] Measurements recorded per swing (tempo, posture, etc.)
- [x] Time per swing under 30 s: 28 s (7-iron clip, 5 swings in 141 s, GPU).
      Faster since (2026-12-29): 7-iron clip 124 s (25 s per swing); short
      one-swing clip 18 s (was 52 s)
- [~] List of saved swings to reopen later: the home screen lists them
      (by day and club, with tempo) since 2026-12-30; opening one is not
      built yet
- [ ] Offer to delete the original video (needs a different file picker)

Step 1 sign-off test (from the brief): import a real 240 fps clip, swings
found without help, skeleton holds through the downswing, 3D turns
smoothly, Discard deletes, time per swing measured.
All six met on 2026-12-27 with the 7-iron range clip. Open extras: saved
swings list, delete original.

## Step 2. Hands-free recording
- [x] Phone's real camera limits for other apps (240 fps at 1080p works)
- [x] 240 fps rolling buffer, saves seconds before and after impact
- [x] Impact sound trigger (tested with claps)
- [ ] Body check confirms a real swing. Course test 2026-12-30: heard the
      tee shot but saved nothing (log lost). Likely cause found and fixed
      (one hidden wrist pulled the hands low at the top); now keeps its own
      log file on the phone. Not yet re-tested
- [ ] You: one range or course test with real swings using the Record button

## Step 3. 3D cleanup and scaled body
- [x] Smoothing, fixed limb lengths, hands on the grip, feet planted
- [x] Height sets the scale (Your body: ft, in, lb)
- [x] Guessed joints shown faded; mannequin sized from height, weight, sex
- [x] Body built from the video (left/right and up/down from the picture,
      depth from bone lengths, stance from the pose model, centred under the
      hips); feet planted with real proportions; camera tilt levelled; knee
      bend follows the video (within about 5 deg on 6 swings checked); heel
      lift only as the video shows
- [x] 3D club trace by phase colour, trace-as-it-plays, target/camera
      markers; ball where the club sat still; club meets the ball at impact
      (guessed); backswing kink smoothed
- [ ] Joint limits (extra, not needed for sign-off)
- [ ] Known club length from the club chosen (extra; today: shaft length
      measured at address)
- [x] You: 3D is good enough ("Looks good", 2026-12-28, after two rounds
      of changes)

## Step 4. Clubhead path (irons first)
- [x] Clubhead marking tool on the phone
- [x] Range footage filmed (4 clips, about 20 iron swings)
- [x] Auto-mark about 1,100 frames (PC script, checked by Claude by eye):
      999 with a clubhead, 52 not visible. Kept off GitHub.
- [x] You: checked the 58 frames Claude was unsure about
      (label set done: 1,109 frames, 1,057 with a clubhead)
- [x] Licence decided: permissive only (Apache/MIT/BSD), so the app can be
      sold later. No Ultralytics YOLO (AGPL).
- [x] Clubhead model trained on the PC (own small model, from scratch):
      held-out swings, median miss about 6 px, 99% visible/hidden right
- [x] Clubhead model in the app (ONNX Runtime, MIT), tested on the phone:
      median miss about 7 px, same as the PC
- [x] Fast enough: 4 threads, 11 ms/frame, 7-iron clip 29 s per swing
- [x] Tracker: smooths the path and fills gaps up to 70 ms (typical
      miss 6.9 to 4.2 px; tuned on one clip)
- [x] Clubhead path drawn in video and 3D (replaces the hands path;
      3D depth is estimated from the swing pattern, not measured)
- [x] You: 3D clubhead path looks right (2026-12-28)
- [x] Clips at 60 fps or below: club path marked an estimate, club path
      at impact not measured (tested with 60 and 30 fps copies of a swing)
- [x] Club path, plane and over-the-top measured from the clubhead
      (plane and over-the-top checked by eye on one swing; club path is a
      low-confidence estimate, not checked against a launch monitor)

## Step 5. Review against pro data (irons first)
- [x] Check golfdb licence and video rights: not usable (non-commercial
      licence; YouTube footage with no stated permission). CaddieSet (MIT)
      checked too: amateurs, no video
- [x] You: chose both published numbers and filming strong players
      (2026-12-29)
- [x] Published numbers: tempo only so far (Yale shaft-sensor study, 12
      playing pros, 5-iron: ratio 2.5 to 3.5, backswing about 0.7 to 0.8 s).
      Tempo now timed from the clubhead like the study. Shown in Numbers
      with its source (seen on the phone; the rounding fix not yet seen).
      7-iron clip on the phone: all 5 swings 2.55 to 2.98 : 1, inside
- [ ] Club path range: USGA launch study (by skill level) could not be
      read here (site blocks automated reading); open it yourself if wanted
- [~] Pro ranges from GolfDB (2026-12-31; allowed since you said pro data
      may be copyrighted or non-commercial, the app is not for sale): 77
      down-the-line iron swings, 31 PGA/LPGA players, run through this
      app's own tracking on the phone (test-only batch mode). Irons:
      spine tilt 28.7 to 39.1 deg, shaft angle 46.7 to 55.9 deg, hips
      toward ball -5.9 to +14.2 % torso. Clubhead vs plane line (2027-01-01,
      clubhead model v4 trained on pro frames), judged as two cards:
      going back -15 to 83, coming down 13 to 82 % torso (26 and 28
      players; rough, pro clips under 100 fps); not yet seen on the phone.
      Driver (2027-01-02, 131 GolfDB swings, 52 players): spine tilt 22
      to 36, shaft angle 38 to 46, hips toward ball -2.8 to 16.4; no
      club plane or tempo range for driver yet. In the
      app's cards (rounded: 29 to 39, 47 to 56, -5.9 to 14.2); checked on
      the phone with the short 7-iron clip: all three "In pro range"
- [ ] You: film strong players (plan below)
- [x] App: mark a saved swing as a reference swing (golfer, level,
      handicap, consent) and build ranges from them. Tested on the PC (8
      of your swings treated as 8 golfers) and on the phone (form, Save
      off until permission is ticked, stored data, set rebuilt; the test
      swing was then deleted). Ranges show from 5 golfers per club type.
- [ ] App: remove one golfer's swings (if they withdraw consent). Needs
      the saved swings list (not built)
- [ ] Pro ranges per club type (never invented; my number alone if none)
- [~] New review screen (design agreed in the HTML mockups): film and 3D
      side by side, clubhead trace by phase, plane line, Address/Top/Impact/
      Finish jumps, timeline with tempo, playback at 1/8 to 1x real speed,
      number cards with sourced ranges. Checked on the phone (short 7-iron
      clip): screen reads right, jumps, frame steps, play stops at the end,
      speeds 1/8x, 1/2x, 1x in Split, Video and 3D. 2026-12-30: Split and 3D
      taken out at your request (film only; raw 3D still under "Whole clip
      and tools"); installed, not yet checked on screen
- [~] Import screens from the approved mockup (2026-12-30): home, clip
      check, finding swings with steps and time left, swings found list.
      Built and checked on the phone (short and long 7-iron clips): Home,
      clip check, progress, Cancel, swings found, review and back. Same 5
      swings as before on the long clip. Not re-timed on a cool phone
      (warm: short 26 s, long 146 s; was 18 s and 124 s)
- [x] Review screen findings: measurement, pro range, confidence, why, one
      fix; biggest one or two issues first. Mockup v2 (ui-mockups/
      findings_v2.html, outside the repo) approved and built 2026-12-30:
      cards under the film (tempo, over the top, hips to ball, spine tilt,
      shaft angle); tapping one jumps the film to where it was measured,
      draws it there and opens its recommendation under the card. Film
      zooms to the swing. PC tests pass; on the phone all 5 cards jump,
      draw and open right; you checked the drawings ("Looks right"). Also
      fixed: address numbers were read 0.2 to 0.3 s into the takeaway;
      spine tilt now 34 to 39 deg (was 29 to 34), hips toward ball now
      +2 to +8% (was -1 to -7)
- [ ] "Different from your usual": compare a swing with your own saved
      swings (option B from the findings mockup; waiting for your call)

Filming plan for strong players (draft):
- Who: club or teaching pros and low-handicap players (about 2 or
  better). Label ranges with who they are, not "tour pros". Aim for 10 or
  more golfers; 5 swings each with a 7-iron first, then other clubs.
- Camera: same as your range clips: Samsung Slow motion, down the line
  from behind the hands on the target line, tripod, whole body and club
  in frame, same height and distance every time.
- Permission: written consent from each golfer before filming: what is
  filmed, that only measurements are used to build ranges in an app that
  may be sold, that video stays private on your phone and is never
  posted, and that they can withdraw. Not legal advice: have it checked
  before selling.

## Step 6. Other clubs, then putting
- [ ] You: film driver and woods/hybrids sets
- [ ] Check finder, clubhead and review on those clubs
- [ ] Putt and chip detection (hands never get high)
- [ ] Putting path measurement and a source for pro putting data

## Overall
Step 1 signed off (extras left: saved swings list, delete original). Step 2 built, waiting
on a real-swing test. Step 3 signed off (extras left: joint limits, club length from the
club chosen). Step 4 finished for irons. Next: step 5, review against pro data, starting
golfdb ruled out on licence; tempo has a published pro range, other
ranges wait for filmed strong players (2026-12-29). Step 6 not started.
