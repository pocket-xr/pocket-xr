# 6DoF on the XREAL Aura

Written 2 December 2026. It follows `docs/6DOF-PLAN.md` (10 November 2026), which built the position plumbing.
Only what was observed is stated as fact; the rest is marked untested.

## Where a head position can come from

| Where the Aura is plugged in | Head position | Source |
| --- | --- | --- |
| The Aura's puck (Android XR) | Yes | The puck's own tracking, through Android XR. Pocket XR's windows are Android XR windows, placed in the room by the system. PC VR reads the head from OpenXR (PR #232): Mike walked in SteamVR on 1 December 2026. |
| A phone | Only inside the glasses | The glasses' Spatial Anchor holds their whole picture in the room (Steady mode in 6DoF, 1.4.0). No way to read the glasses' head position from a phone has been found. |

What was looked for (2 December 2026). No phone app or open project found reads the head position of an Aura or a
One series glasses. Every open driver reads the motion sensor stream on TCP 52998 and works out rotation only. XREAL
says the Aura on a phone has no "spatial computing". XREAL SDK 3.1 gives 6DoF only on One series glasses with the Eye,
on its listed phones, in Unity.

Ports 52991 and 52992, read on 3 December 2026 (Aura, firmware 16.1.03, Galaxy Z Flip7). The capture was read-only
over IPv6 (`fe80::fed2:b6ff:fead:cc6a%eth0`); over IPv4 they send nothing. Neither carries a pose:

- 52992 sends about 970 records a second, 134 bytes each, in the same layout as the motion sensor on 52998: gyro in
  rad/s, accel in m/s² (gravity about 9.8), the magnetometer as -3200 (none) and a temperature (26 °C).
- 52991 sends about 17 records a second, 70 bytes each: a timestamp, a counter, a field of 9 to 17 that looks like a
  gain, and five whole numbers that rise and fall together. With the head still, they stepped up and held when a hand
  covered the front of the glasses. That fits a light or proximity sensor, not a position.
- The phone also has a second link to the glasses (`eth1`, 169.254.1.1, `fe80::fed2:b6ff:fead:cc6b`). It carries the
  same streams at the same rates (52991, 52992, 52994, 52996, 52998).

So no head position can be read from the glasses on a phone. Space locked (6DoF) stays unavailable there.

## Joy-Cons with a real position (phone)

A Joy-Con has only a motion sensor. Pocket XR used to place it with an arm model (`JoyConArm`), which guesses the hand
from the Joy-Con's turn. Now, in PC VR and OpenXR games, the hand that the glasses' camera sees holding a Joy-Con
gives that Joy-Con its place (`JoyConHandFix`):

- The arm model still answers at the Joy-Con's own rate, so a swing shows with no delay.
- The camera sees the hand 50 to 100 ms late, about 30 times a second. Each sighting is compared with where the arm
  model put the Joy-Con at the moment of that picture. The gap between the two eases in over about 0.1 s.
- With the hand out of view for 0.3 s, the gap fades out over about 0.5 s, back to the arm model. Nothing ever jumps.
- A sighting is ignored if it is closer than 12 cm to the eyes or farther than 1 m, or too far from where the Joy-Con
  can be.
- A Joy-Con lying still is left alone: its hand is free and becomes a tracked hand in PC VR, as before.

The position is relative to the head. With head tracking that is rotation only (a phone), the hands are still truly
placed against the head, so reaching out, punching and lifting all move the Joy-Con.

It is on by default. Turn it off with the "joycons" preference `hand_fix`.

Status: unit tested (`JoyConHandFixTest`). In the glasses it is untested. In particular, it is not yet known whether
MediaPipe finds a hand that is holding a Joy-Con.

## Joy-Cons on the puck

Puck PC VR does not read Joy-Cons yet. The plan is:

1. Find out what Android on the puck shows for a paired Joy-Con: a gamepad, and its motion sensors through
   `InputDevice.getSensorManager()`. This is untested.
2. Use the hand pose from OpenXR hand tracking (`XR_EXT_hand_tracking`) as the position, with the same
   `JoyConHandFix`.
