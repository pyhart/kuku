# KUKU (mobi-views)

A small web app that sends views and likes to a Mobi book, from a clean page in your browser. You search a book, pick how many views, press Start, and watch the progress ring fill up.

It started as a terminal script. Then I wanted something nicer to look at, so it grew a proper page with a profile, a history, settings, and a dark mode. It also works on a phone.

Mobi signs every API call, so you can't just point `curl` at their server. The signing is already rebuilt in plain Node inside `mt.js`, so this app can log in, search, and read pages like the real app does. It's for your own account and your own learning.

## What you need

- [Node.js](https://nodejs.org) 18 or newer.
- A license key. It is checked against MongoDB. The app connects to it for you (see *Use it on another computer*), or reads `MONGO_URI`. Keys are made, switched off and unlocked only by the owner, with their own tool that is not part of this repo.
- Nothing else. The [instaddr](https://github.com/pyhart/instaddr) helper (it makes the throwaway kuku mailboxes) is inside this project in the `instaddr` folder, and `npm start` starts it too. It also lives in its own repo so other projects can use it. Kuku needs Chrome, Chromium or Edge only for the first login. After that no browser is needed.

## Run it

The same steps work on Windows, Mac and Linux. Open a terminal (PowerShell on Windows, Terminal on Mac or Linux) and type:

```bash
git clone https://github.com/pyhart/mobi-views.git
cd mobi-views
npm install
npm start
```

You will see:

```
mobi-views running on http://localhost:8799
```

Now open **http://localhost:8799** in your browser. Next time you only need `npm start` inside the folder.

I also made `npm run online`. It does the same as `npm start`, then opens the page and keeps this computer reachable from the website (more on that below).

The first time, it asks you to create a login (an ID and a password, at least 8 characters). This can only be done on the computer that runs the app, and only once. After that, anyone who opens the page must sign in with that ID and password. The login is stored as a hash on your computer and in your MongoDB, so a new computer with the same license knows it too. You can change the password later in **Settings > App login**.

Then add your license key in **Settings > License**. Until a valid key is there, only Settings opens.

Want to open it on your phone? Put the phone on the same Wi-Fi, find your computer's IP address, and open `http://YOUR-PC-IP:8799` on the phone.

Different port? Set `PORT` first:

```bash
PORT=3000 npm start             # Mac / Linux
$env:PORT = "3000"; npm start   # Windows PowerShell
```

## Use it on another computer

Your data follows your license through MongoDB, and the database address is never typed on a new computer and never put in GitHub.

**Once, on your main computer:**

```bash
npm run cloud-setup
```

It asks for your app ID and password, then stores the database address in your own Cloudflare project (`mobi-suite.pages.dev`) as a secret and deploys a tiny gateway. It uses the Cloudflare login that `wrangler` already has on that computer.

**On any other computer:**

1. Clone the repo, then `npm install` and `npm start`.
2. Open http://localhost:8799 and type your **ID and password**. The gateway checks them and lets this computer connect to your database.
3. Sign in. Your license key comes back with your login, and your Mobi accounts, saved mailboxes, new-account settings, proxy list, and retries and default numbers are there.

Not synced on purpose: your run history, and the theme (each device keeps its own).

Your license key is saved in the database with your login, so on another computer it is filled in for you and the app only asks for a key if there is none yet. A key is locked to the first computer that uses it. This app cannot unlock it. If you move to a new computer, ask the owner to reset the lock. If the key expired, paste a new one in **Settings > License**. A person added by the admin uses the admin's key, and only the admin can see it.

## Use it from anywhere (mobi-suite.pages.dev)

Your main computer stays online running the app. The website at **https://mobi-suite.pages.dev** is the same app page, and it reaches your main computer through a small relay on your Cloudflare account. Nothing is opened on your router, and no tunnel program is needed. You sign in with your normal ID and password.

**Any computer, from nothing** (needs `git`, [GitHub CLI](https://cli.github.com) signed in to the account that owns the repo, and Node 18+):

```bash
gh repo clone pyhart/mobi-views && cd mobi-views && npm install && npm run online
```

It asks for your app ID and password right in the terminal, once. That is all: the database address, the relay key and your license come to this computer by themselves. No browser window is opened. If you want the page to open, run `npm run online -- --open`. To connect without starting the app, run `npm run connect`.

**Next time, on that computer:**

```bash
npm run online
```

It starts the app and keeps it reachable from the website. You will see `relay: online`. If the computer is off, the website says so. Only one computer should run `online` at a time. Use plain `npm start` when you only want the app on that computer.

**One time only, on a computer that already has the app working** (the very first one): run `npm run cloud-setup`. It asks for your app ID and password, puts the database address in your own Cloudflare project as a secret, and deploys the relay and the website. It uses the Cloudflare login that `wrangler` already has (run `npx wrangler login` first if it does not). After this, no computer is special.

**After you change the app:** `npm run cloud-deploy` puts the new page online. Only one computer should keep the relay on. Other computers just run the app on their own.

## Take it off a computer

If this computer is not yours for good, there is one command that cleans it up:

```bash
npm run remove
```

It stops the app, then deletes the whole `mobi-views` folder: your local accounts, proxies, history, login, license file and `node_modules`. It asks you to type `yes` first. Your database and your Cloudflare project stay as they are, so you can set it up again on any computer and get everything back.

A program cannot delete the folder it is running from, so at the end it starts a tiny helper that waits one second and then deletes the folder. That is why you should close the terminal after it says "Removed".

Other ways to run it:

```bash
npm run remove -- --dry    # only shows what it would delete
npm run remove -- --yes    # does not ask
npm run remove -- --all    # also deletes an old separate instaddr folder next to this one
```

It checks that the folder is really `mobi-views` before it deletes anything, and it refuses to touch a drive root or your home folder.

What it cannot remove from here: the page if you installed it as an app (remove that in your browser or phone), anything your browser saved for the page, and the Cloudflare login that `wrangler` keeps for your user (`npx wrangler logout` takes that away).

## Put it on a PC that stays on

The website only works while one computer runs the app, so I keep it on a PC that never sleeps. Views go from that PC straight to Mobi, so they do not use any Cloudflare limit. The website only carries the page and the progress.

On that PC (needs [Node.js](https://nodejs.org) 18+, `git` and the [GitHub CLI](https://cli.github.com) signed in to the account that owns the repo):

```bash
gh repo clone pyhart/mobi-views && cd mobi-views && npm install && npm run online
```

Type your app ID and password in the terminal when it asks, once. After that, any phone or computer can open **https://mobi-suite.pages.dev**, sign in, and use it. Nothing needs a browser on that PC.

Next time, only this is needed:

```bash
npm run online
```

Tips:
- Turn off sleep for that PC. On Windows: Settings > System > Power > Screen and sleep > set "Sleep" to Never. On Mac: System Settings > Battery or Energy > prevent sleep. On Linux, `sudo systemctl mask sleep.target`.
- Run it on only one PC at a time.
- The license key is locked to one computer. Only the owner can reset that lock.
- If that PC is off, the website says "Your main computer is offline" and tries again by itself.
- To clean a PC, run `npm run remove`.

## Who can sign in

Only people the admin has added. The first login ever made on the app is the admin. In **Settings > Users** the admin can add a person (an ID and a password), change anyone's ID, set a new password for someone, and remove people. Everyone else can only change their own password, not their ID. Nobody can sign themselves up.

Everyone shares the same Mobi accounts, history and license on that app. A user is just another door into the same room.

## Gift box grabber

The **Grabber** tab (website and Android: Settings > Grabber) takes Mobi gift boxes for you. Box ids go up one by one across the whole app, so it follows the newest id and opens a box the moment its chosen slot is free. No group is needed to open a box.

- **Which slot:** Last, First, Middle or Random (a new random slot for every box). Last is the fastest. First and Random can look less suspicious.
- **Which accounts:** each account has two switches. **Grab** lets it take boxes. **Worker** lets it do views, likes and follows. The main account only has Grab.
- **Old boxes:** an optional pass that also takes older boxes that still have free slots.
- **Skip groups:** pick groups whose boxes it must leave alone. Mobi does not say which group a box is from, so the grabber reads it from the live message feed. It only knows groups that a grabber account has joined. A box from any other group is taken. With skip groups on, First and Random wait up to 0.45 seconds on boxes from groups it cannot see.
- Typical speed is 230 to 260 ms after it sees the slot. Settings are saved in `.grabber.json`.

## Groups and chats

On Android, the **Chats** tab lists your groups and the full ranking of 100 groups with member counts.

- Join one group, or all of them, with one account or with every account.
- Chats are saved on the phone, not on the computer. The phone only loads new messages while **Keep chats updated** is on.
- Messages come from Mobi's live message feed (`syncMessage` with no group, moved forward with `min_id`). The first load reads the last day (about 12 seconds), then a refresh takes about 0.1 seconds.
- Send text, quoted replies, voice notes and pictures. Swipe a message to the right to reply.
- Switch the account from the avatar at the top right, like on YouTube.
- Search groups and chats, and export or import your saved chats as a file.
- Accept or decline group invites and join requests.
- Private chats are not built. The live feed had none for the test account, so there was nothing to test against.

## The Android app (KUKU)

The app lives in `android/` and GitHub Actions builds it. The latest build is on the `android-latest` release. It has five tabs: Books (views and likes in one place, with a People search for follow), Chats, Accounts, History and Settings.

**Signed builds and updates.** Builds are signed with one permanent key so each build can update the one before it. The key is not in this repo. It lives in a separate backup folder (`ryanjr-signing`) with a `HANDOFF.md` that explains everything. The build reads four GitHub secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. Without them it builds a debug APK that cannot update.

**Update inside the app.** On start, at most once every 6 hours, the app asks the server for the newest build. If there is one, it offers an update. The download runs in the background through Android's own download manager, so it keeps going (with a system notification) even if you leave the screen, while a progress bar and percent also show in the app. The finished build is cached, so tapping Update again just installs it instead of downloading the same file twice, and a **Reset / re-download** button clears a stuck or corrupt download. You can also use Settings > Update, then tap the Android installer (one tap). The APK is pulled straight from the public `android-latest` GitHub release, so it costs the server and Cloudflare no bandwidth. The server (`appupdate.js`) only reports which build is newest, and for that it uses `GH_TOKEN`, a `.github-token` file, or the GitHub login git already stores on that computer.

## Proxies

Account signups, and optionally the views, can go through proxies so they do not all share your IP. Set them in **Settings > Proxies**: paste a list, use **Test all** to check them, or **Test and clean** to drop the dead ones. **Fetch working proxies now** pulls fresh proxies from free public lists (no sign-up, free sources only), tests each one against Mobi, and adds only the ones that actually work. Turn on **Keep fetching new ones automatically** to keep doing that on a repeating interval in the background. Settings live in `.proxyfetch.json`; the list itself is in `.proxies.json`, shared by the manual and the fetched proxies.

## Install it as an app (PWA)

The page can be installed like a normal app, with its own icon and no browser bar.

- **Computer (Chrome or Edge):** open http://localhost:8799 and click the install icon in the address bar, or go to **Settings > App > Install Mobi Views**.
- **Android:** open the page in Chrome, then menu > **Install app**.
- **iPhone:** open it in Safari, tap Share, then **Add to Home Screen**.

Once installed, the app screen opens fast and still loads without internet. Running views of course still needs internet.

One catch: browsers only allow installing on `localhost` or an `https` address. If you open the page on your phone with plain `http://YOUR-PC-IP:8799`, the page works but the install option is hidden.

## How to use it

1. **Sign in.** Open the **Accounts** tab. Add Mobi accounts as `email:password` lines, or press **Create account** to make a new one (see below). Every account that logs in becomes a worker.
2. **Search a book.** Type a title and tap the one you want. If you already know the episode id, tap "Use episode ID" and type it instead.
3. **Pick a speed.** Light, Standard, Fast or Turbo. Or type your own numbers for *Views* and *Concurrency*. Concurrency means how many requests run at the same time.
4. **Press Start.** It starts right away. The ring shows progress, and you can see how many views were delivered, how many failed, and the speed per second. Press **Stop** any time.

The tabs at the top (or the bottom bar on a phone):

- **Dashboard**: the page above.
- **Grabber**: takes gift boxes (see above).
- **History**: every view run and every like run. Each book shows once with its totals. Tap a book to see all of its runs, newest first.
- **Likes**: search a book and like it from every worker in one tap.
- **Accounts**: switch between Create, Add and Workers. Press **Edit** on a worker to change its name and picture on Mobi, or **Remove** to drop it from the list.
- **Settings**: a short menu of pages (look, performance, proxies, license, new accounts, kuku mailbox, app login, install). Tap one to open it, tap back to return.
- **Profile**: your name, email, user ID, and a hidden version of your token. You can sign out here.

## Create accounts by itself

The Create account card makes one new Mobi account. You pick the mail service in **Settings > New accounts > Mail service**:

- **kuku** needs the bundled instaddr logged in (it drives a real Chrome window, and `npm start` already started it). It takes about 15 to 30 seconds.
- **mail.tm** needs nothing else. It is plain HTTP, so it also works in a terminal on a phone. The code arrives in about 5 seconds. It has fewer domains, so names can run out faster.

1. It makes a throwaway mailbox (`name@domain`).
2. Mobi emails a code to it. The app reads the code from that mailbox.
3. It registers the account and saves it as a worker.
4. It gives the account a random name, and a picture if you put images in the `avatars` folder.

Leave the name empty and it uses your prefix plus the next number (`cindrella0291`, `cindrella0292`, and so on). A name that is taken is skipped. The prefix and the next number are in **Settings > New accounts**. Domains can be switched on or off there too, and the last domain you used is picked for you.

Every new account looks like a different phone: its own device ID, model, Android version, screen, memory, language, timezone and network type. If you have proxies, each signup also goes through a random proxy, so the accounts do not share your IP. The same password is used for every new account. It is saved as you type, with an eye button to show it.

All mailboxes live in one kuku account. You log in to it once in **Settings > Mailbox account (kuku)**, and you can switch to another saved account with one tap.

That page shows the account in use right now: its ID, password (hidden until you tap the eye) and recovery email. You can copy them, download them as a text file, or show a QR code and save it as a picture. Logging in to the account you are already in just says so, instead of failing.

Your accounts, mailboxes and settings are also saved to MongoDB under your license, so a new computer gets them back.

## kuku without a browser (phones, Termux, servers)

kuku.lu asks for a captcha, so a person has to pass it once. I let the person do that in a real Chrome window, one time, on any computer with a screen. After that I save that logged-in session (its cookies) and the app talks to kuku with plain web requests. No browser is needed any more, so it can run in Termux on a phone.

The kuku account's own ID and password are saved in your database too, so you can log in to it on any computer. The saved session is kept in your database under your license, so your other computers and your phone pick it up by themselves. If kuku ever stops accepting it, open Chrome again, log in once more, and a new copy is saved.

In Termux:

```bash
pkg install nodejs git
git clone https://github.com/pyhart/mobi-views.git && cd mobi-views && npm install && npm run online
```

If kuku is not logged in anywhere yet, log in once on a computer with Chrome (**Settings > Mailbox account (kuku)**). mail.tm never needs any of this.

## Clean your proxy list

In **Settings > Proxies**, press **Test and clean**. It is best of 3, but it stops early: a proxy that works twice stays, a proxy that fails twice is removed, and only a split result gets a third test. Many proxies are tested at the same time, so 300 to 400 take under a minute. The proxies that stay are sorted by speed, fastest at the top, and saved in that order. Removed proxies are saved out of the list. If every proxy fails (for example your internet dropped), nothing is removed.

## Phone friendly and light on data

- Pages are short cards, not one long scroll. Cards open only when you tap them.
- The status bar on Android matches the app color, in light and dark.
- Mobi replies are asked for in compressed form, and the app's own files are compressed too, so less internet is used.
- Remove a worker that keeps failing with the **Remove** button in its row. **Remove failed** drops all failed ones at once.

## Why do fewer views fail now?

Each view is one request. Requests fail sometimes: the network drops, or the server is busy. So the app does three things:

- **It retries.** A failed view tries again (4 times by default, you can change it in Settings) and waits a little longer each time.
- **It slows down by itself.** If the server starts saying "too busy", the app sends fewer requests at once. When the server is calm again, it speeds back up.
- **It checks first.** Before a run, it sends one test request. If your login or the episode id is wrong, you get the real reason straight away, instead of 500 failed views.

That test request counts as one view.

## Use it from the terminal

There is also a command-line version:

```bash
npm run cli
```

It asks you to sign in, then you search a book and choose the numbers. At the search prompt you can also type `start`, `online` or `remove` to do the same as the npm commands. They work straight from the command line too:

```bash
node cli.js start
node cli.js online
node cli.js remove
```

You can also skip the questions:

```bash
node cli.js --episode 884700 --views 100 --processes 20
```

## Files

| File | What it does |
| --- | --- |
| `server.js` | The web server and the `/api/...` routes |
| `mt.js` | Talks to Mobi: signing, login, search, read, register, profile and avatar upload |
| `auth.js` | The app login: ID and password, signed session cookie |
| `keycheck.js` | Checks your license key against MongoDB |
| `cloud.js` | Saves accounts, mailboxes and settings to MongoDB |
| `accounts.js` | Your Mobi accounts: logins, creating, editing a profile |
| `mailbox.js` | Talks to instaddr: mailboxes and codes |
| `instaddr/` | The kuku mail helper, started by `npm start`. Also its own repo: pyhart/instaddr |
| `runner.js` | Splits a run across your CPU cores |
| `worker.js` | Does the actual requests: retries and auto speed |
| `cli.js` | The terminal version |
| `grabber.js` | The gift box grabber: follows new box ids, picks the slot, skips chosen groups |
| `groups.js` | Groups and chats: ranking, joining, live message feed, sending text, voice and pictures |
| `appupdate.js` | Gives the Android app the newest signed build from the private release |
| `android/` | The Android app (KUKU), built by GitHub Actions |
| `remove.js` | `npm run remove`: takes the app off this computer, leaves the database alone |
| `online.js` | `npm run online`: starts the app, turns the relay on, opens the page |
| `relay.js` | Keeps this computer reachable from the website (outbound only) |
| `cloud-setup.js`, `cloud-deploy.js` | One-time setup, and redeploy, of the Cloudflare parts |
| `cloud/` | The website functions, the relay worker and the gateway |
| `public/` | The page you see: HTML, CSS, JS and the logo |
| `public/sw.js` | Makes the page work as an installable app (PWA) |

## Good to know

- Your runs are saved in `.history.json`, your accounts in `.accounts.json`, your app login in `.auth.json`, and your license in `.license.json`. They stay on your computer and are in `.gitignore`, so they never get uploaded.
- Every `/api/...` call needs the signed-in cookie, and calls coming from another website are refused. The full list of routes is in [API.md](API.md).
- It talks to `api.itoon.org` by default, because the older server was returning errors. To use another host, set `MT_HOST` before `npm start`.
- It needs Node 18+. That's the only requirement.

## A note

Use your own account, keep the numbers reasonable, and don't use this to bother anyone. It's here for learning how the app works.
