# The app lock

The app lock makes an app ask for your fingerprint, or your phone's PIN,
pattern or password, before it shows anything. Each app has its own app
lock. It is off until you turn it on.

Water, Reminders, Tasks, Notes, Budget and Meals have it.

Where it is: open the app's **Settings**. Under **Security**, tap **App
lock**. The row says **On** or **Off**, or **Needs repair** when the
app cannot read whether the app lock is on
([If the key file of the app lock is damaged](#if-the-key-file-of-the-app-lock-is-damaged)).
Later apps have the same row in their settings. The security screen has a button **App lock** too.

The app lock needs your recovery key. If the app has none yet, it says
"Set up your recovery key first" when you tap **App lock**. Tap **Create
a recovery key**, or **I already have one**. When that is done, the app
lock screen opens by itself ([Recovery key](recovery-key.md)).

To see the screens without an app that has them: from version 0.3.0,
the [Catalog app](apps.md) shows every state of them with sample data.
Open **App lock screens** under **Shared screens**. Catalog has no app
lock: nothing there locks, unlocks or shows the system prompt.

## What it protects, and what it does not

1. **Your files and attachments.** Their keys are behind the system
   prompt. Without your fingerprint or your phone's PIN, pattern or
   password, the app cannot open them. One exception: files that were put
   aside with a damaged file of
   [Notes](notes.md#if-the-file-with-your-notes-is-damaged) or
   [Meals](meals.md#if-the-file-with-your-meals-is-damaged), if they are
   from before your recovery key. Their old key has no prompt. It goes
   when you delete the damaged file.
2. **Your records are only hidden.** Records are things like reminders,
   notes and amounts. The app lock does not encrypt them. It only hides
   them behind the lock screen. Android's own encryption protects them
   while the phone is locked.
3. Sync, backups and reminders go on while the app is locked.
4. The app lock does not protect against someone who breaks Android
   itself, or who makes you unlock the phone.

## Before you turn it on

You need two things:

1. **A screen lock.** A PIN, pattern or password in Android's settings.
2. **A recovery key.** The 24 words on paper
   ([Your recovery key](recovery-key.md)).

**Read this first.** If the phone's screen lock is ever removed, Android
deletes the key of the app lock. Then only your 24 words open this
app's files on this phone again. **If you have also lost the words,
those files can never be opened again on this phone.** Your other
devices and the copy on your sync server are not affected. Keep the
paper safe.

## Turn it on

1. Open the app lock screen and tap **Turn on the app lock**.
2. Read the warning. Tap **I understand, continue**.
3. The app checks that your paper copy exists. How depends on whether
   this phone keeps your recovery key (the security screen says so):
   - **It keeps the key.** Answer the system prompt. Then type the four
     words the app asks for, from your paper, and tap **Check**. If a
     word does not match, the app says so. It never shows the words. If
     you switch to another app or the screen turns off while you type,
     the phone forgets the key it read. When you come back, answer the
     prompt again.
   - **It does not keep the key.** Type all 24 words from your paper,
     as on the screen **Enter your recovery key**. Then tap **Check the
     words**. The words are not kept on the phone by this.
   - **It does not keep the key, but another app of the suite keeps
     the same key**, for example Water. Then the warning also offers
     **Check the words in Water**. Tap it instead of typing all 24
     words. Water opens: tap **Allow**, answer the system prompt, type
     the four words Water asks for, and tap **Check**. Then you are back
     in this app. If it did not work, the warning says so. Try again, or
     type all 24 words.
4. Answer the system prompt once more. This makes the key of the app
   lock.
5. The screen says **The app lock is on**. Tap **Done**.

If you close a prompt, the app lock stays off. Try again when you are
ready.

## Unlock the app

1. Open the app. The lock screen shows, and the system prompt opens by
   itself.
2. Answer it with your fingerprint, or your phone's PIN, pattern or
   password.
3. The app shows the screen you left, as you left it.

If you close the prompt, tap **Unlock** to open it again. Back on the
lock screen leaves the app.

While the app is locked, apps that draw over other apps disappear, so no
other app can put a fake prompt over the lock screen. They come back
when you unlock the app.

## When the app locks

On the app lock screen, tap **Lock the app** and choose:

- **When it leaves the screen.** The default. The app locks each time
  you switch to another app, go to the home screen, or turn the screen
  off.
- **1, 5 or 15 minutes, or 1 hour after it leaves the screen.**

The time is counted with the phone's own clock, which you cannot set
back. The app also always locks:

1. when the phone's screen turns off while the app is on it, and
2. after Android stopped the app, for example after a restart.

**One case to know.** If you choose a time, switch to another app, and
then turn the screen off, the app may stay unlocked until the time you
chose has passed. Android does not always tell a waiting app that the
screen turned off. Choose **When it leaves the screen** if the app must
lock every time.

## Pickers

When the app opens Android's file picker, you are in another app for a
moment. The app has left the screen, and the time starts.

1. If the app must lock, the lock screen shows first when you come
   back.
2. Answer the prompt. The file you picked is still there, and the app
   goes on.

With **When it leaves the screen**, nobody who finds your phone in the
file picker can get back into the app without the prompt. With a time,
they can until that time has passed.

Android's photo picker, which Meals opens for **Choose photos**, is
different. It opens over the app, so the app has not left the screen and
does not lock behind it. Whoever closes the photo picker is in the app
without the prompt. If the phone's screen turns off, the app locks there
too.

## The app lock screen asks first

While the app lock is on, the app lock screen asks for the system prompt
each time it opens, before it shows anything. If you close the prompt,
the screen closes. So someone you hand the open app to cannot turn the
app lock off, choose a longer time, or show the text of notifications.

The app lock screen also keeps other apps away, as the screens of the
recovery key do
([Other apps on your phone](recovery-key.md#other-apps-on-your-phone)):

1. Apps that draw over other apps disappear while it shows.
2. A tap under another app's window does nothing.
3. Only accessibility tools, such as TalkBack, can read it.

## Notifications

While the app lock is on, a notification shows only its kind, for
example **Drink reminders**, **Reminders** or **Task reminders**, and
the text "The app lock hides this notification. Open the app to see
it." It has no buttons then: a reminder of Water shows no **Drank** and
no **Later**, and one of Reminders or Tasks no **Done** and no **Snooze
10 min**. A tap opens the app, behind its lock screen.

1. To show the text again, turn on **Show the text in notifications** on
   the app lock screen. Notes, Budget and Meals show no notifications,
   so their app lock screens have no such switch.
2. When you turn that switch off, or turn the app lock on while the
   switch is off, the notifications that are already showing change to
   the hidden form.
3. The switch keeps its setting when you turn the app lock off. If it
   was on, notifications show their text also after you turn the app
   lock on again. The switch shows only while the app lock is on, so
   look at it then.

## Recent apps and screenshots

- While the app lock is on, the app shows blank in the list of recent
  apps.
- Turn on **Hide in recent apps and block screenshots** to also block
  screenshots and screen recording of the app. This works with the app
  lock on or off. The app stays in the list of recent apps, blank.

## Turn it off

1. Open the app lock screen and answer the prompt.
2. Tap **Turn off the app lock**, then **Turn off**.

The app then opens without the prompt.

## If the screen lock was removed

If the phone's screen lock is removed while the app lock is on:

1. The app lock is reset. The app says so.
2. Your records, sync and reminders go on.
3. **The app's files stay closed** until you enter your 24 words. Tap
   **Enter the words** in the message, or on the app lock screen. No
   app keeps the recovery key once the screen lock is removed. After
   you set a screen lock again and enter the words in one app of the
   suite, which then keeps them, another app with the same recovery
   key can tap **Get the keys from** that app instead of typing them
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
4. Set a screen lock again, then turn the app lock on again.
5. If you no longer have the words, open the app's **Settings**, tap
   **Recovery key**, and tap **I do not have those words**. You can then
   create a new recovery key, or enter other words. What you typed stays.
   The app's files stay closed for good, so look for the words first.
   Notes and Budget have this button from version 1.1.2 on, Reminders
   from version 1.1.1 on, Meals from version 1.0.1 on, and the other apps
   from their next version on
   ([If you no longer have the words](recovery-key.md#if-you-no-longer-have-the-words)).

If the app was unlocked when the screen lock was removed, it keeps its
files open, and says that the app lock is off.

## If the key file of the app lock is damaged

The lock screen first asks you to try again. If that fails too, it says
that the file is damaged. Then tap **Enter the words to repair** and
enter your 24 words. The files open again, and the app lock is off. The
app says so, and you can turn it on again. Older versions do not ask you
to try again first: Notes and Budget before version 1.1.2, Reminders
before version 1.1.1, Meals before version 1.0.1, and the other apps
until their next version.

Sometimes the damage hides whether the app lock is on, or the phone
cannot read the key file at all. The app then
stays locked, also if you never turned the app lock on, and shows blank
in the list of recent apps. Notifications hide their text. The app lock
screen shows no setting, and the row **App lock** in **Settings** says
**Needs repair**, until the file is repaired:

1. Tap **Unlock** and answer the prompt. The app opens. It locks again
   as soon as you leave it.
2. Its files stay closed. Tap **Enter the words to repair** and enter
   your 24 words. The files open again, and the app lock is off. The
   app says so, and you can turn it on again.
3. If the app has no recovery key, no words can repair the file. Open
   the app's **Settings**, tap **Recovery key**, and tap **Give up these
   files**. The app asks first. Those files can then never be opened
   again ([If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing)).

On a phone without a screen lock, the app lock cannot be on, so the
app opens as usual.

## Preview builds

A preview build is an app from a pull request, for testing. Never type
your real recovery words into one, also not to turn on its app lock.
Make a new recovery key in it for testing.
