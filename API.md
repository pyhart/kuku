# mobi-views API

The page talks to the server with plain JSON over `/api/...`. You can use these routes from a script too. Every route except the three `auth` ones needs the cookie you get from signing in, and most also need a valid license.

If you are not signed in you get `401 {"auth": true}`. If the license is missing or off you get `402 {"license": true}`.

## Sign in

| What | Method | Route | Body |
| --- | --- | --- | --- |
| Is a login set up, am I signed in | GET | `/api/auth/state` | none |
| Create the first login (this computer only, once) | POST | `/api/auth/setup` | `id`, `password` |
| Sign in | POST | `/api/auth/login` | `id`, `password` |
| Sign out | POST | `/api/auth/logout` | none |
| Change password | POST | `/api/auth/password` | `current`, `next` |

```bash
curl -c jar -H "content-type: application/json" -d '{"id":"me","password":"my-long-password"}' http://localhost:8799/api/auth/login
curl -b jar http://localhost:8799/api/accounts
```

After 6 wrong passwords from one address, sign in is paused for 2 minutes.

## License

| What | Method | Route | Body |
| --- | --- | --- | --- |
| Status | GET | `/api/license` | none |
| Show the saved key | GET | `/api/license/key` | none |
| Save a key | POST | `/api/license/activate` | `key` |
| Remove it from this computer | POST | `/api/license/deactivate` | none |

## Accounts

| What | Method | Route | Body |
| --- | --- | --- | --- |
| List accounts and login progress | GET | `/api/accounts` | none |
| Add accounts from text | POST | `/api/accounts/import` | `text` (one `email:password` per line), `login` (default true) |
| Log in again | POST | `/api/accounts/login` | `scope`: `pending`, `failed` or `all` |
| Stop logging in | POST | `/api/accounts/stop` | none |
| Remove accounts | POST | `/api/accounts/remove` | `scope`: `failed` or `all`, or `emails`: a list to remove |
| Change a name and picture | POST | `/api/accounts/profile` | `email`, `nickname`, `image` (base64), `imageName` |

## Create an account

| What | Method | Route | Body |
| --- | --- | --- | --- |
| Domains, password, prefix, counter, kuku account | GET | `/api/accounts/create/info` | none |
| Create one account | POST | `/api/accounts/create` | `name` (optional), `domain` (optional, last used if empty), `password` (optional) |
| Save the shared password | POST | `/api/accounts/create/password` | `password` |
| Save new-account rules | POST | `/api/accounts/create/settings` | any of `prefix`, `next`, `off` (list of domains), `last`, `proxy`, `randomProfile` |
| Log in to, log out of, or forget a kuku account | POST | `/api/accounts/create/mailbox-login` | `id`, `password`, `remember`, `confirmcode`, or `logout: true`, or `forget: id` |
| Choose the mail service | POST | `/api/accounts/create/settings` | `provider`: `kuku` or `mailtm` (also `prefix`, `next`, `off`, `proxy`, `randomProfile`) |
| Start instaddr if it is not running | POST | `/api/accounts/create/start` | none. Returns `result`: `running`, `started`, `missing`, `failed` or `remote` |
| Read the kuku account in use | GET | `/api/accounts/create/mailbox-account` | none. Returns `id`, `password`, `recovery` |

`create` answers `{ok, email, uid, nickname, note}` or `{ok: false, step, message}`. The `step` is `input`, `mailbox`, `otp`, `register` or `busy`. Only one account is made at a time.

## Views and likes

| What | Method | Route | Body or query |
| --- | --- | --- | --- |
| Search books | GET | `/api/search` | `q` |
| Book detail | GET | `/api/detail` | `id` |
| Start a run | POST | `/api/start` | `episodeId`, `totalViews`, `processes`, `retries` |
| Stop a run | POST | `/api/stop` | none |
| Live progress (server-sent events) | GET | `/api/events` | none |
| Current state | GET | `/api/status` | none |
| Start liking | POST | `/api/likes/start` | `novel`, `mode` (`all` or `first`), `emails` |
| Stop liking | POST | `/api/likes/stop` | none |
| Liking progress | GET | `/api/likes/status` | none |
| Connect this computer to your database (first run, this computer only) | POST | `/api/db/connect` | `id`, `password` (the gateway checks them) |
| Read or save the settings that follow your license | GET, POST | `/api/prefs` | `prefs`: `retries`, `defViews`, `defProcs`, `notify` |
| Check every mail domain against Mobi | POST | `/api/accounts/create/check-domains` | none. Returns `checked` and `blocked` |
| Run history | GET | `/api/history` | none. Each item has `kind`: `view` or `like` |
| Clear history | POST | `/api/history/clear` | none |

## Proxies and profile

| What | Method | Route | Body |
| --- | --- | --- | --- |
| Read proxy settings | GET | `/api/proxy` | none |
| Save proxy settings | POST | `/api/proxy` | `enabled`, `mode`, `fallbackDirect`, `text` |
| Test the proxies | POST | `/api/proxy/test` | `text` |
| Test 3 times, keep the ones that worked at least twice, remove the rest | POST | `/api/proxy/clean` | `text` (optional, defaults to the saved list) |
| The signed-in Mobi profile | GET | `/api/profile` | none |
| Show the full session token | GET | `/api/session/token` | none |

## Gift box grabber

| What | Method | Route | Body |
| --- | --- | --- | --- |
| Status, settings, stats, log and the accounts you can pick | GET | `/api/grabber` | none |
| Change settings (any of them) | POST | `/api/grabber` | `enabled`, `old`, `mode` (`last`, `first`, `middle`, `random`), `exclude` (list of group ids to skip), `lang` (server code, 0 = any; only boxes from that server count, known only from joined groups), `scope` (`all`, `joined`, `only`) with `only` (group ids, used when scope is `only`), `oldOnly`, `safe` (object: `on`, `delayMin`, `delayMax`, `maxBoxes`, `maxPoints`, `restEvery`, `restMin`, `skip`; off by default), `accounts` (emails that grab), `noWorker` (emails that must not do views, likes or follows) |

## Groups and chats

| What | Method | Route | Body or query |
| --- | --- | --- | --- |
| Joined groups and the ranking of 100 | GET | `/api/groups` | `email` (optional) |
| Every conversation the live feed has seen | GET | `/api/groups/conversations` | `email` |
| Join groups in the background | POST | `/api/groups/join` | `ids` (optional, default all joinable), `emails` |
| Progress of that join | GET | `/api/groups/job` | none |
| One chat's recent messages (from the live feed) | GET | `/api/groups/chat` | `id`, `email` |
| Send text, or a quoted reply | POST | `/api/groups/send` | `id`, `text`, `email`, `reply` (`id`, `text`, `type`) |
| Send a voice note (AAC in an m4a) | POST | `/api/groups/voice` | `id`, `audio` (base64), `dur` (seconds), `email` |
| Send a picture (JPEG or PNG) | POST | `/api/groups/image` | `id`, `data` (base64), `w`, `h`, `email` |
| Invites and join requests | GET | `/api/groups/notices` | `email` |
| Accept or decline one | POST | `/api/groups/review` | `conv`, `id`, `action`, `email` |

## App updates

| What | Method | Route | Body |
| --- | --- | --- | --- |
| The newest Android build number and size | GET | `/api/app/update` | none |
| Download that APK | GET | `/api/app/apk` | none |

## People pages

- `GET /api/people/works?id=` a person's books as `{items:[{id,title,image,views,tags,kind}], lang}`. Mobi lists works in the viewer's language, so the server tries en, id, fr, es, pt, th, vi until one has results.
- `GET /api/people/posts?id=` a person's posts, or the following feed when `id` is empty. `{items:[{id,text,at,likes,comments,liked,user,images}], next}`.
- `GET /api/people/find?word=&page=` book search `{items,next,total}`. `GET /api/people/find/hot` the popular search words.
- `GET /api/people/user?id=` also returns `cover, frame, gender, vip, chat, mutual`.
- `POST /api/people/post` makes a post with the main account. Body: `text`, `images` (list of base64 JPEG, up to 9), `youtube` (link), `work` (book id), `topics` (topic ids).
- `POST /api/people/post/delete` body `id`. `POST /api/people/post/like` body `id`, `on` (true to like, false to unlike).
- `GET /api/people/post/comments?id=&page=` the comments of a post `{items:[{id,text,at,likes,replies,liked,author,user,replyTo,recent}], next}`; `recent` holds the first replies.
- `GET /api/people/post/replies?post=&id=&page=` all replies of one comment.
- `POST /api/people/post/comment` body `postId`, `text`, `commentId` and `replyId` (for a reply), `mentions` (list of `{name,id}`; the text must contain `@name`).
- `POST /api/people/post/comment/like` body `id`, `postId`, `on`, `reply`; for a reply also send `commentId` (the parent comment id).
- `GET /api/people/topics?word=` topics for the hashtag picker (hot topics when `word` is empty).
- `GET /api/people/library` what the main account read lately. `GET /api/people/notices` the system notices.
- `POST /api/people/block` body `id`, `on`.
- `GET /api/people/language`, `POST /api/people/language` body `lang`: the story language of the main account (en, id, vi, th, es, pt, fr, zh, tw, ar, de, it, nl).
- `POST /api/session/switch` body `email`, or `main: true`: sign the app in as a stored account without asking for a password.

## Gmail and own email for new accounts

| What | Method | Route | Body |
| --- | --- | --- | --- |
| Gmail settings (address, next number, on or off) | GET | `/api/gmail` | none |
| Save the Gmail address and its Google app password (checked by logging in) | POST | `/api/gmail` | `email`, `password` |
| Use Gmail plus addresses for new accounts, or stop | POST | `/api/gmail` | `use` |
| Forget the Gmail settings | POST | `/api/gmail` | `remove: true` |
| Own email: send the code | POST | `/api/accounts/create/manual/send` | `email` |
| Own email: type the code, create the account | POST | `/api/accounts/create/manual/finish` | `email`, `code`, `password` |

When Gmail is on, every new account gets the next address `name+k2@gmail.com`, `+k3`, and so on. The server reads the code from the inbox with the app password.

- `GET|POST /api/daily?regions=en,id` reads or claims the daily bonus of each listed language server (en, id, es, pt, fr, de, th, vi, ar), one every 3 seconds. Answer has `regions[]` with `region`, `ok`, `total`, `left`, `claimed`, `message`.

- `POST /api/grabber/reset` sets the grabber counters (grabbed, points, missed, old boxes already empty) back to zero. The counters are saved in `.grabber-stats.json` and survive a restart.
