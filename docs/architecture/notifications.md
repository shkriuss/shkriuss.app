# Notifications and alarms

How an app of the suite reminds the user at a set time. All of it is the
module `core/notify`. No other module may use Android's alarms or
notifications ([CLAUDE.md](../../CLAUDE.md)). The decisions are in
[ADR 0010](../adr/0010-exact-alarms-and-reminder-storage.md) and
[ADR 0030](../adr/0030-how-core-notify-keeps-alarms.md).

Water, Reminders, Tasks, Calendar and Repairs use it.

## At a glance

| Part | Choice |
|---|---|
| Alarms | Android's `AlarmManager`, `setExactAndAllowWhileIdle` with `RTC_WAKEUP`: at the exact time on the wall clock, also when the device sleeps |
| Notifications | Android's `NotificationManager` and `Notification.Builder`. No library. |
| Permissions | `POST_NOTIFICATIONS`, `USE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`, in the module's manifest ([permissions.md](../security/permissions.md#apps-that-use-corenotify)) |
| Lint | `MissingPermission` is suppressed on the one function that sets an alarm, because lint does not know `USE_EXACT_ALARM` ([ADR 0030](../adr/0030-how-core-notify-keeps-alarms.md), point 10) |
| Receivers | Three, in the module's manifest. None is exported. |
| Buttons | At most three on a notification. Android's notification list asks for the phone's unlock first. None while the app lock hides the text ([ADR 0034](../adr/0034-notification-buttons.md)) |
| Where the reminders are | In the app's own database. `core/notify` stores no reminder. |
| What `core/notify` stores | The ids and times of the alarms it registered, and whether the user was asked for the permission. No title, no text. |
| Before the first unlock | Nothing runs and nothing fires ([ADR 0010](../adr/0010-exact-alarms-and-reminder-storage.md)) |
| Libraries added | None |

## What an app does

1. The app class implements `NotifyHost` and builds one `Notify` when
   the app starts:

   ```kotlin
   class WaterApp : Application(), NotifyHost, SecurityHost {
       override val notify: Notify by lazy {
           Notify(
               this,
               listOf(drinkChannel),
               reminders,
               reminders,
               Clock.System,
               hidesText = appLock::hidesNotificationText,
               buttons = reminders,
           )
       }

       override fun onCreate() {
           super.onCreate()
           appLock.start()
           notify.start()
       }
   }
   ```

   The parts of `SecurityHost` are in
   [security-screens.md](security-screens.md#what-an-app-does-for-the-app-lock).

2. It hands over five things:
   - **The channels.** Each is a `NotifyChannel`: a fixed id, a name and
     a description from the app's string resources, and how much it
     interrupts at the start (`ChannelImportance`).
   - **An `AlarmSource`.** It answers one question: which alarms does
     the app want from now on? The app reads that from its records.
   - **An `AlarmHandler`.** It runs when an alarm fires. The app reads
     the record and shows a notification.
   - **A `Clock`**, the one from `core/data`. A test passes its own.
   - **`hidesText`.** It answers whether notifications must hide their
     text now ([While the app lock is on](#while-the-app-lock-is-on)).
     It has no default, so that no app can forget it. An app with the
     app lock passes `AppLockWatcher.hidesNotificationText`. An app
     without one passes `{ false }` and says so in a comment.
   - **A `ButtonHandler`**, only if its notifications have buttons. It
     runs when the user presses one
     ([Buttons on a notification](#buttons-on-a-notification)).
3. After every change to a reminder, the app calls `notify.sync()`. That
   is all. It never sets or removes a single alarm itself.
4. A screen that turns reminders on asks `notify.state(channel)` and
   shows what it says ([the states](#the-permission-and-the-states)).
5. The first channel in its list is where `core/notify` shows that a
   reminder could not be shown
   ([How alarms are kept right](#how-alarms-are-kept-right)). It is the
   channel of the app's reminders.

An alarm is an id and a time: `Alarm(AlarmId, atMillis)`.

- The id is the `id` of the record, or a fixed name such as
  `next-drink`. It has 1 to 64 characters: letters, digits, `.`, `_`
  and `-`. It is never user content. An app cannot use
  `core-notify-ask-again`: that alarm is `core/notify`'s own
  ([How alarms are kept right](#how-alarms-are-kept-right)).
- The time is in milliseconds since 1970-01-01T00:00:00Z, like every
  timestamp of a record.

### Rules for the app's `AlarmSource`

1. Name every alarm that should fire from now on, each id once.
2. Work out each time from the record and the time zone of this moment,
   with `java.time`. A reminder "every day at 09:00" then follows a new
   time zone and the change to summer time by itself.
3. A time in the past is allowed. That alarm fires within seconds. This
   is how a reminder that was missed while the device was off shows up
   late. An app that does not want late reminders leaves them out.
4. After the handler ran for an alarm, name its next time, or leave it
   out.
5. It is called on a background thread, so it may read the database.
6. **Until the handler ran, an alarm that is due is still wanted.**
   Keep naming it with its time. A sync can run in the seconds between
   an alarm's time and the moment it reaches the handler: the start of
   the app, when Android starts the process for that very alarm, runs
   one first. An app whose rule counts "from now" would name the next
   time then, and the alarm would be dropped. Water keeps a due alarm for
   one minute, unless its handler ran
   ([spec.md](../apps/water/spec.md#when-the-next-reminder-comes), rule
   7).

### Rules for the app's `AlarmHandler`

1. It runs on a background thread and has a few seconds.
2. Doing it twice must give the same result as doing it once. If the app
   stops in the middle, it runs again for the same alarm later. It runs
   again also if the app forgot an alarm that fired
   ([How alarms are kept right](#how-alarms-are-kept-right)). It then
   writes what it writes for any alarm, and what it shows is not shown.
3. It shows notifications through the `Notifications` it is given.
4. If it fails, `core/notify` shows a notice in place of the reminder
   ([How alarms are kept right](#how-alarms-are-kept-right)). So
   whatever keeps the alarm from being named again is written in any
   case, also when the handler fails: before showing, as Water does
   ([spec.md](../apps/water/spec.md#how-water-uses-corenotify)), or
   after showing, as Reminders does
   ([spec.md](../apps/reminders/spec.md#the-rule)). The error then still
   reaches `core/notify`.

## The parts

| Class | What it is for |
|---|---|
| `Notify` | The entry point. `start`, `sync`, `hideShownText`, `state`, `permissionAnswered`, `settingsIntent`, and `notifications`. |
| `ShkNotificationButton`, `ButtonPress`, `ButtonHandler` | A button on a notification, the press the app gets back, and what the app does with it ([Buttons on a notification](#buttons-on-a-notification)). |
| `NotifyHost` | The interface of the app class. Android creates the receivers itself, so nothing can be passed to them through a constructor. They reach the app's `Notify` through the app class. |
| `Alarm`, `AlarmId`, `AlarmSource`, `AlarmHandler` | What the app names and gets back. |
| `AlarmScheduler` | The small interface in front of `AlarmManager`: `set` and `cancel`. `AlarmManagerScheduler` is the real one. A test passes one that only keeps a list. |
| `AlarmSync` | The rules below. Internal. |
| `AlarmRegistry` | The small file with ids and times. Internal. |
| `NotifyChannel`, `ChannelImportance` | A notification channel. |
| `Notifications`, `ShkNotification` | Showing and removing a notification. |
| `NotifyState` | What a screen shows about the permission and the channel. |
| `PermissionQuestion` | The state of the question for notifications, for the ViewModel of a screen that asks ([The permission and the states](#the-permission-and-the-states)). |
| `AlarmReceiver`, `SystemEventReceiver`, `ButtonReceiver` | The three receivers. |

## How alarms are kept right

There is one way in for every cause. A sync asks the app's `AlarmSource`
for everything it wants now and makes Android's alarms match. A reboot,
an update, a new time zone and a changed reminder all run the same
code.

A sync does this:

1. It asks the app for its alarms.
2. It leaves out every alarm that already fired with the same id and
   the same time.
3. It takes the 100 soonest of the rest. Android allows one app 500
   alarms. An app with more reminders still gets every one: each alarm
   that fires ends in a sync, which registers the ones after it.
4. It removes from Android every alarm it registered earlier that is no
   longer among them.
5. It sets every alarm that is new or has a new time.
6. At a start of the app, and after one of Android's four broadcasts,
   it sets all of them again, also those it already set. Android may
   have dropped its alarms since, and setting an alarm twice leaves one
   alarm.
7. It writes the ids and times into its file.

Why step 5 leaves the other alarms alone: Android fires no alarm sooner
than about 5 seconds after it was set. Setting an alarm again that is
almost due would make it late.

When Android fires an alarm:

1. The handler runs only if that alarm is registered and its time has
   come on the clock. Anything else is an old or repeated broadcast, or
   the alarm with which `core/notify` asks again, and is dropped. So
   **a reminder shows once for one id and time.**
2. Then the alarm is written down as fired, and a sync follows. That
   sets the next time of a reminder that repeats.
   - If the broadcast was dropped, that sync sets all alarms again.
     Android's alarms and the file may differ then.
3. "Fired" is written after the handler, and after the notice of a
   handler that fails (point 5). If the app stops before, the alarm fires
   again at the next sync. So the user had the reminder or the notice
   whenever an alarm counts as fired.
4. "Fired" is written also when the handler fails. A reminder that
   cannot be read fails once, and not at every start of the app.
5. **When the handler fails**, the user sees a notice in place of the
   reminder, on the app's first channel: the channel's name, such as
   "Drink reminders", and "A reminder could not be shown. Open the app to
   see it." It has no buttons and nothing of the app's own. Its key is
   the alarm's id, so the app's next notification for that alarm
   replaces it. A tap starts the app anew on its start screen, with the
   alarm's id as the intent's identifier, as a tap on a reminder of
   Water, Reminders, Tasks, Calendar or Repairs does: a screen of the app
   that is open closes, so no second one opens on top of it. Reminders opens the form
   of the reminder with that id, Tasks the list and the form of the
   task with that id, Calendar the day and the sheet of the event with
   that id, and Repairs the thing and the form of the entry with that id.
   Then the sync runs as after any alarm, so the
   next reminder is set. This is the owner's
   decision, for every app ([Open](#open), item 6). Without it, the
   failure would stop the app's process in the background, and the next
   reminder would be set only at the next start of the app.

Five more rules:

- **The clock was set back.** An alarm that is written down as fired at
  a time that is now in the future is due again. The mark is dropped
  and the alarm is set.
- **One thread.** Every sync and every fired alarm of an app runs on one
  worker thread, one after the other.
- **The app cannot name its alarms.** If the app's `AlarmSource` fails,
  for example because its database cannot be read, a sync changes
  nothing: the alarms registered before stay. At a start of the app,
  and after one of Android's four broadcasts, they are set again. The
  next sync asks the app again. An alarm that fires meanwhile runs the
  handler as usual; if that fails too, the user sees the notice
  (point 5).
  - The alarm that just fired is gone, and its next time is not known.
    So `core/notify` makes sure that a next sync comes: it sets one
    alarm of its own, `core-notify-ask-again`, for 15 minutes later. It
    is not written into the file, and the app's handler never gets it.
    When it fires, a sync sets all alarms again, or, if the app still
    cannot name them, sets it for 15 minutes later once more. A sync
    that works removes it. But if Android ended the app's process in
    between, that sync does not know of it. The alarm then fires once
    more, and costs one more sync.
  - It is not set while the database is damaged. Reads then fail until
    the user answers the app's question, and each answer starts the app
    anew
    ([data.md](data.md#a-damaged-file)).
- **The file cannot be written.** If the disk refuses a write of the
  file, as when it is full, nothing stops. The alarms that a sync set
  stay set. After an alarm fires, the notice of a failed handler still
  shows, and the sync still runs. The next write that the disk takes
  brings the file up to date. An alarm whose "fired" was not written
  may fire again at the next start of the app, as after a stop inside
  the handler (point 3).
- **The app forgot an alarm that fired.** The disk can refuse what the
  app's handler wrote, and take the file of `core/notify`. If the
  database cannot be read right after, and the app stops, the app names
  the same alarm again when it runs the next time. It fired, so it is
  not set, and until the app knows that, it names no later time. So the
  app's handler gets that alarm again, and then the app is asked for its
  alarms once more. This happens at the start, before the app reviews
  what is on screen, so the app knows that notification again and keeps
  it. If the app cannot name its alarms at the start, it happens in the
  first sync in which it can.
  - `Notifications.show` shows nothing in that handler, and a handler
    that fails brings no notice. The user had the reminder, or the
    notice in its place.
  - It never happens for an alarm that fired while the app has been
    running since: the app knows of that one, also if the disk refused
    what it wrote. An alarm that the app names even then stays done, and
    does not go to the handler again while the app runs.
  - The alarm stays written down as fired, also when the app has gone on
    to its next time or names none any more. The disk may refuse the
    app's write once more, and nothing may show twice at the next start.
  - That ends when the app then names yet another time for it, as after a
    snooze or in another time zone, or when the app runs the next time and
    names another time or none. If the app names the old time after that,
    the alarm shows, as it does without this fault. That happens after a
    trip to a zone further west and back: the app's own mark went back with
    the clock. In silence, the reminder would be lost, and a snooze with
    it.
  - The last two points hold also for each later alarm of that reminder,
    for as long as the app runs.
  - It helps only if the app still names the alarm. Water names a
    reminder for one minute. If Water starts later than that, its next
    reminder comes at its time, but its review removes the one on screen.

## When alarms are registered again

| Moment | What Android does | What `core/notify` does |
|---|---|---|
| The app starts | | `Notify.start()` makes the channels, posts the shown notifications again in the hidden form if the text must be hidden, hands the app an alarm again that fired and that the app forgot ([How alarms are kept right](#how-alarms-are-kept-right)), lets the app review what is on screen ([The end of a notification](#the-end-of-a-notification)), and runs a sync that sets all alarms again. |
| The app changes a reminder | | The app calls `Notify.sync()`. New and changed alarms are set. |
| An alarm fired | The alarm is gone. | The handler runs, then a sync as after a change. |
| 15 minutes after the app could not name its alarms | The alarm of `core/notify` itself fires. | A sync sets all alarms again. |
| Reboot | Every alarm is forgotten. After the first unlock, Android sends `BOOT_COMPLETED`. | `SystemEventReceiver` runs a sync that sets all alarms again. |
| The profile of the app starts (a secondary user, Private Space unlocked) | The same as a reboot, for that profile. | The same. |
| App update | The app is stopped, its notifications are taken off the screen, and its alarms can be lost with it. Android sends `MY_PACKAGE_REPLACED`. | The same. Nothing shows those notifications again ([what users read](../user/reminders.md#after-an-update-of-an-app)). |
| The time changed | Android sends `TIME_SET`, and fires what is now due. | The same, and the app reviews what is on screen, with `timeChanged`. |
| The time zone changed | Android sends `TIMEZONE_CHANGED`. | The same. The app works out its times again. |
| "Force stop" in Android's settings | Every alarm is dropped, and the app gets no broadcast until the user opens it. | Nothing can be done. The next start of the app runs a sync. |

The change to and from summer time needs no broadcast. The app names the
next time of a reminder after each alarm, and `java.time` already knows
the change.

The receivers keep their broadcast open until the work is done
(`goAsync`). For an alarm, Android keeps the device awake that long.

## What goes where

Hard rule 10: no user content is logged. `core/notify` logs nothing at
all.

| Where | What is there |
|---|---|
| The alarm at Android | The time, and a broadcast to `AlarmReceiver` of this app with the alarm id. No title, no text, no extras. |
| The file `app.shkriuss.core.notify.xml` in the app's private storage | For each registered alarm its id and time. For each fired alarm its id and time. Whether the user was asked for the permission. |
| The notification | The title and text the app's handler read from its database at that moment, and the labels of its buttons. They go to Android to be shown. While the app lock hides the text: only the channel's name and a fixed text, and no buttons. Its end, if it has one, as a time in its extras. |
| A button's press | A broadcast to `ButtonReceiver` of this app: the notification's key, the button's action, the notification's time and the button's fixed value. No text. |

- The file is in credential-encrypted storage, like the database. It
  can be read only after the first unlock.
- The file is not in a backup. After a restore, the app calls
  `Notify.sync()`, so the alarms follow the restored data. A
  notification that is showing is the app's to take away, if it no
  longer fits. Water does both in one step
  (`WaterReminders.afterRestore`;
  [spec.md](../apps/water/spec.md#after-a-restore)).
- A notification is shown with `VISIBILITY_PRIVATE`. On a locked screen
  Android shows its text only if the user lets the lock screen show all
  notification content.
- A tap opens a screen of the same app. `Notifications.show` refuses any
  other target.

## While the app lock is on

Decided by the owner, with the app lock
([security-screens.md](security-screens.md#the-app-lock)).

1. While the app lock is on, a notification shows only the name of its
   channel, for example "Drink reminders", and the text "The app lock
   hides this notification. Open the app to see it." It is the same
   while the app is unlocked, so nothing changes when the app locks.
2. The app lock screen has a switch, "Show the text in notifications".
   It is off by default. With it on, notifications show their title and
   text as when the app lock is off.
3. When the app lock is turned on, or the switch is turned off, the
   notifications already showing are posted again in the hidden form,
   so no old text stays in the notification shade. They keep their key,
   tap target, icon, time and end, lose their buttons, and make no new
   sound (`setOnlyAlertOnce`). `Notify.hideShownText()` does it, on the
   module's one worker thread, after any alarm handler that is running.
   The app lock calls it through the `onTextHidden` it was given.
   `Notify.start()` does the same at every start, before its sync, in
   case the app stopped between storing the choice and hiding the text.
   Android drops an update of a notification when an app posts more
   than about five a second, and the old text then stays. So the posts
   come a quarter of a second apart, each as a step of its own on the
   worker: a timer thread of the module waits, so alarms and presses run
   in between. Each is read again just before it is posted, and one the
   app removed meanwhile stays removed. A second after the last one, any
   notification of the app that still shows its old form is removed: the
   text leaves the shade, also at the cost of the notification. A post
   that fails counts as one that Android dropped: the run goes on, and
   that check removes it. A removal that fails does not stop the others.
   If a step fails, or the timer cannot take the next one, the check
   runs at once and the run ends. A
   notification in the hidden form carries a mark that says so, and
   nothing more. One with the mark is not posted again, so a start while
   the text is hidden waits for nothing. While steps are still to come,
   the receivers of `core/notify` end their broadcasts only after the
   last one. So when Android starts the app for an alarm, a press or one
   of its broadcasts, it keeps the app running until no text is left.
4. If the state of the app lock cannot be read, the text is hidden.
   When the app lock's watcher first finds it so, or its read fails, it
   calls `onTextHidden`, so the notifications already showing are
   posted again in the hidden form, as in point 3. `Notifications.show` also
   hides it when `hidesText` itself fails.
5. A notification that is hidden stays hidden after the app lock is
   turned off. New ones show their text again.
6. The title and text the app gives are never stored by `core/notify`,
   so a hidden notification cannot be shown again with its text. A tap
   opens the app, behind the lock screen.

## Buttons on a notification

Water's **Drank** and **Later** are the first. The rules for every app
are in [ADR 0034](../adr/0034-notification-buttons.md).

1. A notification has at most three buttons, each a
   `ShkNotificationButton`: the label it shows, an action (a fixed name
   such as `drank`, never text) and a fixed value (such as an amount in
   millilitres).
2. Each button asks Android for the phone's unlock before it runs
   (`setAuthenticationRequired`). In Android's own notification list,
   nothing happens without the unlock. `ButtonReceiver` does not check
   the phone's lock. An app with notification access can press a button
   without the unlock, and a check in the receiver would not stop such
   an app, which can wait for the unlock
   ([threat-model.md](../security/threat-model.md#other-apps-on-the-phone)).
3. While the app lock hides the text, a notification has no buttons. A
   notification posted again in the hidden form loses them. A press
   that comes then, from a button that an app with notification access
   kept, does nothing: the handler is not called and the notification
   stays. The same holds when the state of the app lock cannot be read.
4. A press is a broadcast to `ButtonReceiver` of this app, which is not
   exported. The button's pending intent is immutable, and Android keeps
   one for each key, action and time of the notification and value of
   the button. So the next notification with the same key gets pending
   intents of its own, and an older button keeps its own time and value.
   A notification shown again with another value gets new ones too, so a
   button kept from before still does what its label said. It carries the
   notification's key, the button's action, the notification's time and
   the button's value. No text.
5. `ButtonReceiver` hands the press to the app's `ButtonHandler` on the
   one worker thread, after any alarm handler that is running. It does
   so only while a notification with the press's key is on screen. A
   press that comes once it is gone, because the user swiped it away or
   the app or Android removed it, does nothing. Only an app with
   notification access can send one then.
6. Android does not remove a notification when one of its buttons is
   pressed. The app does: it removes it, and calls `notify.sync()` if the
   press changed an alarm.
7. The app decides whether a press still counts, from its time: a button
   works once, and only while its notification is the one the app shows
   for that reminder.
8. A press that fails changes nothing more. The notification stays, so
   the user can open the app.
9. An app that puts buttons on a notification passes a `ButtonHandler`
   to `Notify`. `Notifications.show` refuses buttons otherwise.

## The end of a notification

A notification can have an end, `ShkNotification.endsAtMillis`. Android
removes it then (`setTimeoutAfter`). Water ends its reminder at the next
midnight, so yesterday's numbers never show as today's. The end is kept
in the notification as a time, so a notification posted again in the
hidden form keeps the same end. A notification whose end has passed is
not shown. The time left until the end comes from one reading of the
clock, and a notification with no time left is not shown either: Android
takes a timeout of 0 or less as no end at all.

Android counts the end from the moment of the post, in real time. So
after the clock is moved, even within the day, it no longer comes at
the moment it was meant for, and after a change of the time zone that
moment is no longer the local midnight. A stop of the app between a
change to a record and the removal of its notification leaves the
notification too. For these, an app can pass a
`ShownReview` to `Notify`. It gets the app's notifications on screen,
each as `OnScreen`: its key, its time, its end, the value each button
carries (none in the hidden form, nor in one posted before an update
of the app that kept no values), and whether it shows the hidden
form, never its text. An app never shows a hidden one again with its
text (point 5 of "While the app lock is on"). It
runs on the worker at every start, and after each of Android's four
broadcasts with `timeChanged` true. A review that fails changes nothing
more: the sync still runs.

- Reminders removes a notification whose reminder is deleted or not
  stored. Tasks removes one whose task is deleted, not stored, done or
  has no reminder, and one whose **Done** carries another reminder
  number than the task has now
  ([spec.md](../apps/tasks/spec.md#the-notification), point 5).
- Calendar removes one whose event is deleted, not stored or has no
  reminder, whose time is not the one Calendar stored as showing, or
  whose date was changed or cancelled alone. One of its own reminders
  stays if the storage refused to store it
  ([spec.md](../apps/calendar/spec.md#the-notification), point 4).
- Repairs removes one whose entry is deleted, not stored or has no next
  one, or whose time is not the one Repairs stored as showing. The
  reminder of its next one stays if the storage refused to store it
  ([spec.md](../apps/repairs/spec.md#the-notification), point 4).
- Water removes its reminder when it is from an earlier day, when it is
  not the reminder Water stored as showing, or when reminders are off,
  as after **Start empty**. The notice of a failed reminder, which has
  no end, stays until the next reminder replaces it. After every change
  of the time, Water shows one of today again with today's numbers, the
  amount its **Drank** button had, and the new midnight as its end,
  unless it shows the hidden form, which has no numbers, or its
  **Drank** amount cannot be read back. It is `quiet`: posted again with
  `setOnlyAlertOnce`, so no new sound or vibration.

## Channels

1. An app lists all its channels when it builds `Notify`.
2. `Notify.start()` tells Android about them at every start. A channel
   that exists keeps the user's choices. Only its name and description
   are updated, for example after a change of language.
3. The id of a channel never changes. Android keeps the user's choices
   under it.
4. The importance is only the start value. After the channel exists,
   only the user can change it.
5. `core/notify` never deletes a channel.

## The permission and the states

Android shows a notification only after the user allowed it. The
question is Android's own dialog for `POST_NOTIFICATIONS`. A screen of
the app starts it.

`Notify.state(channel)` answers what a screen shows:

| State | What it means | What the screen does |
|---|---|---|
| `Ready` | Notifications of this channel are shown. | Nothing. |
| `NotAsked` | The user was never asked. | It explains what the reminders are for. Then it starts Android's question for `Notify.PERMISSION`. When the answer is in, it calls `notify.permissionAnswered()`. |
| `Denied` | The user said no, or turned the app's notifications off. | It says that reminders will not appear. It offers a button that opens `notify.settingsIntent(channel)`, Android's notification page for the app. The app does not ask again. |
| `ChannelOff` | Notifications are allowed, but the user turned this channel off. | It says so, and offers the same button. It opens the channel's page. |

- The screen asks for the state every time it comes to the front. The
  user can change the answer in Android's settings at any moment.
- After one "no", the app never shows Android's question again. The way
  back is the settings page, which always works. Android itself stops
  showing the question after the second "no".
- **Alarms fire in every state.** The handler runs, so a reminder that
  repeats moves on. Android drops the notification. That is why the
  screen must say clearly that reminders are silent.
- `USE_EXACT_ALARM` and `RECEIVE_BOOT_COMPLETED` are granted at install.
  The user is not asked and cannot take them away.

`PermissionQuestion` holds this for one channel, so that no app writes
the rules of asking again. The ViewModel of the screens that ask keeps
one:

| Part | What it does |
|---|---|
| `permission` | The state, as last read from Android. |
| `asking` | Whether the app's own dialog is open, the one that explains before Android asks. |
| `refresh()` | Reads the state again. The screen calls it every time it comes to the front. |
| `ask()` | Reads the state again, and opens the dialog only for `NotAsked`. After "Not now" it opens the dialog again. |
| `close()` | Closes the dialog, for each of its buttons. After "Continue", the screen starts Android's question. |
| `answered()` | Calls `notify.permissionAnswered()` and reads the state again. From then on `ask()` opens nothing. |
| `settingsIntent()` | The page of Android's settings for that channel. |

Water, Reminders, Tasks, Calendar and Repairs use it. When the app asks,
its dialog, and the line for each state, with their words, are the app's.
`core/notify` has no screen. Water's is the first: a dialog that explains, then Android's
question, and a line on Today and in Settings for each state
([spec.md](../apps/water/spec.md#asking-for-notifications)).

## Limits of Android

These are not choices of the suite. The page for users is
[reminders.md](../user/reminders.md).

| Case | What happens |
|---|---|
| After a reboot, before the first unlock | The app's storage is locked. Nothing runs, no alarm is registered, nothing fires. After the unlock, Android sends `BOOT_COMPLETED`, the alarms are registered again, and a missed reminder that the app still names fires late. The opt-in mode of [ADR 0010](../adr/0010-exact-alarms-and-reminder-storage.md), point 5, is not built. |
| Private Space, locked | Android stops every app in it. They cannot run and cannot show notifications. When it is unlocked, its apps are told as after a reboot. |
| A secondary profile | Its apps run only while the profile is running. After a reboot it is not running until the user switches to it and unlocks it. "End session" stops it. While it runs in the background, alarms fire, and the notification belongs to that profile. |
| An alarm for the next few seconds | Android fires no alarm sooner than 5 seconds after it was set. An alarm for an earlier moment, or for the past, fires then. Two alarms that become due together can arrive in either order ([emulator-tests.md](../development/emulator-tests.md#what-the-notify-tests-showed)). |
| Deep sleep | The alarm wakes the device. Android limits how many such alarms one app may fire in an hour while the device sleeps deeply. Up to 100 alarms of one app can wait, so many reminders close together can reach that limit. Android then fires the rest late, and each app does with them what it does with a missed reminder ([rule 3](#rules-for-the-apps-alarmsource)). |
| "Force stop" | See the table above. |

## Tests

Unit tests, on the JVM. They are in `core/notify/src/test/`:

| Test class | What it checks |
|---|---|
| `AlarmSyncTest` | The rules of "How alarms are kept right", with a clock the test moves and a stand-in for Android's alarms: what is registered, that an alarm fires once and not before its time, changed and removed reminders, a reminder that repeats, a reboot, a missed alarm, the clock set forward and back, a new time zone, more than 100 alarms, a handler that fails (the notice, before the alarm counts as fired, and the sync after it), an app that cannot name its alarms, a file that the disk refuses to write (the notice, the sync and the alarms set), an alarm that fired and that the app forgot (it goes to the handler again, once in each process, shows nothing and gets its next time, also while the disk still refuses the app, when that handler fails, and when the app comes back to the old time), and that a change in the app does not set the other alarms again. |
| `AlarmManagerSchedulerTest` | What is asked of `AlarmManager`: exact, on the wall clock, waking the device, one alarm for each id, a broadcast that only this app can send and that carries only the id. |
| `NotifyTest` | `Notify` as an app uses it, on Robolectric's Android: the channels, a notification when an alarm fires, the four states and the settings pages, and that the alarms are registered again after each of the four broadcasts. The broadcasts reach the receivers through the module's manifest. The hidden form while the app lock is on, also when `hidesText` fails, and the shown notifications posted again in it with the same key and tap target and no new alert, also at the next start, also when a post, a removal, a step or the timer fails. The buttons: their labels, the unlock, their pending intents and what a press carries, a press through the receiver, at most three, none in the hidden form. An old button keeps its own time and value after the next notification with the same key, and a button that was kept does nothing while the text is hidden, or once its notification was swiped away. The end of a notification, kept in the hidden form, also when it is a millisecond away. The notice when a handler fails, and that the next alarm still comes. A reminder that fired and that the app forgot, and its notice: it stays on screen at the next start, does not come back if it was swiped away, and the next one comes at its time. |
| `PermissionQuestionTest` | `PermissionQuestion` on a real `Notify`: the dialog opens only while Android has not asked, again after "Not now", and never again after an answer, also at the next start. It asks by what Android allows at that moment, a refresh opens and closes nothing, and each question is about its own channel. |
| `ManifestTest` | The module's manifest: the three permissions and no other, three receivers, not exported, nothing that runs before the first unlock, exactly the four broadcasts, and no intent filter on the receivers of alarms and buttons. |
| `NotifyBoundaryTest` | No other module under `android/` names `AlarmManager` or a notification class of Android or AndroidX. It reads source, like `CryptoBoundaryTest` ([build.md](../development/build.md#unit-tests)). |

The clock in these tests is `TestClock` of `core/testing`. Nothing in
`core/notify` reads the device's clock itself.

The module's test fixtures hold `NotifyTestDevice`, for the unit tests
of an app with reminders, on Robolectric's Android. It reads what a
notification shows and which alarms wait, and does what the user and
Android do: allow notifications or not, turn a channel off, press a
button, swipe a notification away, keep one on screen for the moment
before Android removes it, fire an alarm, forget the alarms at a reboot,
send a broadcast.
So an app's tests check its reminders without naming Android's alarm and
notification classes, which `NotifyBoundaryTest` forbids also in tests.
The APK rules check fails an app that holds one of its classes
([build.md](../development/build.md#test-fixtures)).

Tests on an emulator, with a real Android and the device's clock, are in
[emulator-tests.md](../development/emulator-tests.md#the-tests-of-corenotify).
That page also lists what no emulator can check.

## Open

1. The screen for the permission, and its words. Each app has its own.
   Water's is the first
   ([The permission and the states](#the-permission-and-the-states)).
2. Buttons on a notification. Water's **Drank** and **Later** are the
   first
   ([Buttons on a notification](#buttons-on-a-notification),
   [ADR 0034](../adr/0034-notification-buttons.md)).
3. A notification that is not a reminder, for example progress in the
   Sync app. Today every app that uses `core/notify` gets all three
   permissions and all three receivers. The Sync app shows no
   notification in its first version
   ([spec.md](../apps/sync/spec.md#decided-by-the-owner), point 2).
4. A GrapheneOS device: after a reboot, in a secondary profile and in
   Private Space. Closed. Water's reminders behave as
   [Limits of Android](#limits-of-android) says:
   1. After a reboot, nothing fires and nothing shows before the first
      unlock. After it, the alarms are registered again without the app
      being opened, and a reminder comes at its minute. Water skips a
      reminder whose time passed more than a minute ago
      ([spec.md](../apps/water/spec.md#when-the-next-reminder-comes)).
   2. A secondary profile fires its reminders while it runs in the
      background, and they belong to it. GrapheneOS passes them to the
      current user only with **Send notifications to current user** on.
      After "End session", nothing fires until the profile runs again.
   3. While Private Space is locked, nothing fires. After the unlock,
      the next reminder is registered, and a missed one is skipped.
   4. After "Force stop", nothing fires until the app is opened.
   5. After a change of time zone, the next reminder moves to the new
      local time.
5. What a notification shows while the app lock is on. Decided by the
   owner ([While the app lock is on](#while-the-app-lock-is-on)).
6. What the user sees when an app's alarm handler fails. Decided by the
   owner, with the reminders of Water: a notice from
   `core/notify` in place of the reminder, and the next reminder still
   comes ([How alarms are kept right](#how-alarms-are-kept-right), when
   Android fires an alarm, point 5).
7. What happens when an app's `AlarmSource` fails. Decided by the
   owner: the alarms registered before stay, and the next sync asks
   again, so a sync does not stop the app's process
   ([How alarms are kept right](#how-alarms-are-kept-right)). What the
   app's screens do with the same failure is the app's own.
