// Modified by Leonardo Merza, 2026. See NOTICE.
// The testing checklist's content: sections and items in data/checklist.md's order. Imports nothing.
// Items marked "given" there are copied word for word; the others are written from what each one checks.

export type ChecklistItem = { id: string; title: string; how?: string }
export type ChecklistSection = { title: string; items: ChecklistItem[] }

export const CHECKLIST: ChecklistSection[] = [
  {
    title: `The server on a Mac (docs/INSTALL.md, "On a Mac")`,
    items: [
      {
        id: 'mac-install',
        title: `The curl line installs the server`,
        how: `In Terminal at the Mac, run the curl line from the guide. It needs no sudo and shows no Gatekeeper warning. Then open a new terminal: hypernova and claude are on your PATH.`,
      },
      {
        id: 'mac-status',
        title: `hypernova status and doctor say it runs`,
        how: `status says the service is active and starts when you log in. doctor marks each piece ok, or says how to fix it.`,
      },
      {
        id: 'mac-login',
        title: `It comes back after a restart`,
        how: `Restart the Mac and log in: the service starts at login, not at boot. hypernova status says active again, and the phone reconnects.`,
      },
      {
        id: 'mac-asks',
        title: `What macOS asks is what the guide says`,
        how: `The guide's "After the install": a Background Items Added notice, "node" asking for a folder, the firewall asking about incoming connections. Note anything that reads differently: none of it has been seen on a person's own Mac.`,
      },
      {
        id: 'mac-shell',
        title: `Claude Code is connected`,
        how: `Your status line in Claude Code should look exactly as before. In a new terminal, run claude: it starts in a shared terminal, and hn ls lists it.`,
      },
      {
        id: 'mac-get-app',
        title: `Getting the app onto the phone works`,
        how: `hypernova pair says where to get it: the releases page, or the server's own download page. Download it, allow installs from the browser when Android asks, and install. It updates the Hypernova you already have.`,
      },
      {
        id: 'mac-pair-code',
        title: `Pairing with the QR code works`,
        how: `Run hypernova pair with the phone on the Mac's network. In the app, tap Scan and point it at the code: it pairs with no other tap, the phone names the server, and Terminal says "Paired with …". Refuse the camera once: it says so and offers Paste. Then, with another code, try the phone's own camera: your browser warns once about the server's certificate (Advanced, then Proceed), the page opens Hypernova, and it asks "Add this server?" before it pairs. If the camera only shows text, use "Paste pairing link" in the app.`,
      },
    ],
  },
  {
    title: `First steps on the phone`,
    items: [
      {
        id: 'ph-onboarding',
        title: `The first screens explain the three setup steps`,
        how: `Before pairing with any server, open the app and read its first screens. They should tell you the three steps: install the server, run hypernova pair on it, and scan with the app. Note anything that is unclear.`,
      },
      {
        id: 'ph-home',
        title: `Home lists your live and ended sessions`,
        how: `Open Home. The Sessions tab should hold your live sessions and the History tab the ones that ended. Use the project filter to narrow either tab to one project. The sessions should be your real ones.`,
      },
      {
        id: 'ph-notify',
        title: `Notifications while connected and when you're needed`,
        how: `When Android asks for permission to notify, allow it. While connected, you should see one quiet ongoing notification naming the computer and how many sessions are working, like "MacBook Air · 1 working". Lock the phone and let a session need an approval: a "Needs you" notification should come, and tapping it should open that session. In Settings, "Stay connected in the background" turns this behaviour off.`,
      },
      {
        id: 'ph-usage',
        title: `The usage card agrees with /usage`,
        how: `Look at the usage card, last in Home's list. In Claude Code, run /usage. The two should agree.`,
      },
      {
        id: 'ph-connection',
        title: `The app reconnects by itself after Wi-Fi drops`,
        how: `Turn Wi-Fi off on the phone for a moment, then on again. The app should show that it's reconnecting, then get back by itself.`,
      },
    ],
  },
  {
    title: `Sessions from the phone`,
    items: [
      {
        id: 'ph-newproject',
        title: `New project makes a folder with a git repository`,
        how: `Tap New session, then New project, and give it a name. On the computer, a new folder with that name should appear in the projects folder (~/Programming), with a git repository in it.`,
      },
      {
        id: 'ph-newsession',
        title: `A first task streams its reply and shows its work`,
        how: `Start a session with a small first task, for example a page called index.html with a starfield. The reply should stream in. While it runs, the work should show as tool cards and terminal output.`,
      },
      {
        id: 'ph-approval',
        title: `Shell command approvals are answered from the phone`,
        how: `Give a task that runs a shell command, like git status. It should ask for approval, and you answer it from the phone. Over a few such asks, try each of Allow, Always and Deny.`,
      },
      {
        id: 'ph-always-scope',
        title: `Always: the rule, edited, and where it goes`,
        how: `Ask it to run "npm test" (or any command) and tap Always on the card: a sheet shows Claude Code's rule, quick widenings (Bash(npm test *), Bash) and This session / This project / Everywhere. Pick This project and save: the rule appears in the project's .claude/settings.local.json and the Permissions tab's rules in effect, and the same command no longer asks. Try This session (nothing saved; it shows as the session's own) and a widened rule. The card itself looks as before.`,
      },
      {
        id: 'ph-allow-several',
        title: `Allow these N, from the session sheet`,
        how: `Ask for two or more agents in parallel that each run a command needing approval. With two or more asks waiting, open the session sheet → Permissions: "Asks waiting" lists each command; "Allow these N", confirmed once, allows each. Deny stays one at a time on the cards in the chat.`,
      },
      {
        id: 'ph-question',
        title: `Multiple-choice questions and plan mode work from the phone`,
        how: `Ask Claude to ask you a multiple-choice question before it starts, and answer it from the phone. Then try plan mode, and answer that from the phone too.`,
      },
      {
        id: 'ph-question-steps',
        title: `Several questions, one at a time`,
        how: `Ask it to "ask me two questions with AskUserQuestion, one of them multi-select". The card shows "1 of 2", Back and Next keep your picks, a dot jumps, and Send answers on the last only works once both are answered; the buttons stay in view, also while typing under Other. Then leave another such ask unanswered for 10 minutes: in the terminal card, Back, Next and the chips should move between the questions there, and Submit answers send them.`,
      },
      {
        id: 'ph-interrupt',
        title: `Interrupt stops a long task`,
        how: `Start a long task, then press Interrupt while it runs. The task should stop.`,
      },
      {
        id: 'ph-queue',
        title: `A prompt sent while Claude is busy waits its turn`,
        how: `While Claude is busy, type and send a second prompt. It should wait at the bottom of the chat marked "YOU · QUEUED", under the line "Claude reads it when this step finishes". Once Claude takes it, it should turn into an ordinary message of yours.`,
      },
      {
        id: 'ph-continue',
        title: `An unanswered approval is denied, and Continue resumes`,
        how: `Optional: leave an approval unanswered for 10 minutes. It should be denied, with a note saying so. A Continue button should pick the session up again.`,
      },
    ],
  },
  {
    title: `Sessions started in a terminal`,
    items: [
      {
        id: 'tm-appear',
        title: `A session started in a terminal shows on the phone`,
        how: `Open a new terminal window (you use Alacritty) in any project, run claude and ask it something. The session should appear on the phone with its messages. In the terminal it should look and behave exactly as without Hypernova.`,
      },
      {
        id: 'tm-approval',
        title: `A terminal session's approvals work from either side`,
        how: `In such a session, answer one approval on the phone and one in the terminal. When the terminal answers first, the card on the phone should close.`,
      },
      {
        id: 'tm-continue',
        title: `A prompt from the phone goes into the same terminal`,
        how: `Send a prompt from the phone to that terminal session. It should be typed into the same terminal window, in the same session, not a copy of it.`,
      },
      {
        id: 'tm-plain',
        title: `Plain uses of claude are unchanged`,
        how: `In a terminal, run claude --version, claude mcp list and echo hi | claude -p "say ok". Each should work as it always did. command claude should run it without sharing.`,
      },
    ],
  },
  {
    title: `Shared terminals`,
    items: [
      {
        id: 'st-view',
        title: `The terminal view shows the real Claude Code screen`,
        how: `In a session, tap the terminal icon at the top right. You should see the real Claude Code screen on the phone. Pinch it: the text size should change.`,
      },
      {
        id: 'st-keys',
        title: `Typing and the key bar work in the terminal view`,
        how: `Tap the screen: typing should come up. Try each key on the key bar: esc, tab, ⇧tab (it cycles the permission modes), the arrows (useful in a menu such as /model), ^C, paste and Enter. Each should do what it says.`,
      },
      {
        id: 'st-size',
        title: `The terminal size follows whoever is typing`,
        how: `Open the session on the computer and on the phone. While you only watch, the phone should show the computer's window whole, small. Once you type on the phone, the terminal should fit the phone. Typing on the computer again should give the size back to the computer's window.`,
      },
      {
        id: 'st-close',
        title: `Closing, detaching and bringing back shared sessions`,
        how: `Close the terminal window of a shared session: the session should end about 30 seconds later, as Claude Code always did. A session opened on the phone before its window is closed should keep running there instead. Ctrl+\\ in the window should detach it. hn ls should list the shared sessions, and hn attach <id> should bring one back into a terminal as it is.`,
      },
      {
        id: 'st-open',
        title: `The laptop icon opens a phone session on the Mac`,
        how: `Start a session on the phone and open its terminal view. Tap the laptop icon: the session should open, live, in a terminal window on the Mac.`,
      },
      {
        id: 'st-restart',
        title: `Shared sessions survive a restart of the service`,
        how: `Restart the background service: on a Mac run launchctl kickstart -k gui/$(id -u)/com.prudnikweb.hypernova.daemon, on Linux systemctl --user restart hypernova. Running shared sessions should not stop. They should keep going and be back on the phone within a few seconds.`,
      },
    ],
  },
  {
    title: `Pictures and files`,
    items: [
      {
        id: 'at-photo',
        title: `Photos from the gallery reach Claude`,
        how: `In a session, tap the paperclip, then Photos. Pick one or two pictures, write a question and send. Each picture's chip should show a spinner until it has reached the computer, and Claude should be able to see the picture.`,
      },
      {
        id: 'at-camera',
        title: `A camera photo of some writing can be asked about`,
        how: `Tap the paperclip, then Camera. Take a photo of something with writing on it (a screen, a sign) and send it with a question about what it says.`,
      },
      {
        id: 'at-file',
        title: `Files can be sent, with or without text`,
        how: `Tap the paperclip, then Files. Send a PDF or a text file with a question about it. Sending files with no text at all should work too.`,
      },
      {
        id: 'at-terminal',
        title: `A photo sent to a terminal session is read`,
        how: `Send a photo to a session that's open in a terminal window. The window should show a mention like @"…/attachments/…" ahead of the text, and Claude should read the picture.`,
      },
      {
        id: 'at-new',
        title: `A new session can start with an attachment`,
        how: `Open the New session sheet: Photos, Camera and Files should be under the prompt. Start a session with an attachment: it should work.`,
      },
      {
        id: 'at-chat',
        title: `Sent pictures and files show in the chat`,
        how: `Look at a message you sent with attachments. Its pictures should show as thumbnails and its other files as tiles, above its text. Tapping one should open it.`,
      },
    ],
  },
  {
    title: `Notifications, commands and chat`,
    items: [
      {
        id: 'nt-banner',
        title: `Banners for other sessions slide in at the top`,
        how: `With one session open on the phone, let another session finish, ask for approval or fail. A banner should slide in at the top. Tapping it should go to that session; swiping it up should dismiss it.`,
      },
      {
        id: 'nt-quiet',
        title: `No banner for the session you're looking at`,
        how: `Keep a session open, in its chat or its terminal view, until it finishes. No banner should come for it.`,
      },
      {
        id: 'nt-background',
        title: `A notification comes when a session finishes in the background`,
        how: `Put the app in the background and let a session finish. A "Session updates" notification should come, and tapping it should open that session.`,
      },
      {
        id: 'nt-update',
        title: `A newer app release is offered`,
        how: `Once the server has fetched a newer release of the app, the phone should show an Update banner one time. Settings should say that a newer Hypernova is on the computer, with a "Get the update" button.`,
      },
      {
        id: 'nt-commands',
        title: `Typing / lists skills and commands`,
        how: `In a session's prompt box, type /. It should list your own skills and commands first, then Claude Code's, each with one line saying what it does. Type letters after it: the list should narrow. Tap one: it should go in the box, with what it takes shown above it. The New session prompt should have the same list.`,
      },
      {
        id: 'nt-command-output',
        title: `Commands sent from the phone show their answers`,
        how: `In a shared session, send /effort high from the phone. It should show as the message "/effort high", stop saying Sending, and Claude Code's answer should appear beneath it. Send /doesnotexist: it should not stay on Sending either, and a warning should say the command isn't known.`,
      },
      {
        id: 'nt-menu',
        title: `The /model picker works as a card`,
        how: `In a shared session, send /model from the phone: Claude Code's model picker should show as a card. Turn on "Use this session only", pick a model and answer the "Switch model?" question on the card. Try Cancel too. The terminal should then show the choice that was made.`,
      },
      {
        id: 'nt-busy',
        title: `Replace and send, and sending right after Interrupt`,
        how: `In a shared session, type text into the terminal on the computer without sending it, then send a message from the phone. A card should show the typed text with "Replace and send". Also send something, press Interrupt straight away, and send again: the second should just go.`,
      },
      {
        id: 'nt-mode',
        title: `The status line switches the permission mode`,
        how: `Tap a session's status line (IDLE · model · mode). It should offer the permission modes Ask, Edits, Plan and Auto. Picking one should also switch a shared terminal on the computer.`,
      },
      {
        id: 'nt-copy',
        title: `Any message's text can be selected for copying`,
        how: `Long press any message, yours or Claude's. Its text should be selected for copying.`,
      },
      {
        id: 'nt-tables',
        title: `Tables in replies fit the phone and copy well`,
        how: `Ask Claude to compare three options with their cost, for a table with a column of numbers: it should show as a card with the numbers right-aligned in a monospace font, and nothing should scroll sideways on the phone. A wide table (six columns or more) should wrap its text to fit, scroll sideways only when it still can't fit, and fade at its edges. In plan mode, a table inside a plan should sit inside the plan's card. Selecting from one cell across two rows and pasting should give one cell per line. With TalkBack on, each row should be read as one stop (like "Option A. Cost: $3"), and its actions menu should have Copy table.`,
      },
      {
        id: 'nt-string',
        title: `The status line shows what Claude is doing`,
        how: `Send a prompt. The status line at the top should say what Claude is doing (THINKING, BASH …) with a running timer. The small mark at the start of that line should turn until the reply has arrived.`,
      },
      {
        id: 'nt-session',
        title: `Web pages can be allowed for the whole session`,
        how: `In Ask mode, ask for some web research. On an approval for a web page, tap "Allow all web pages this session": the other web page approvals that are waiting should clear too, and no more should come for that session. Commands should still ask.`,
      },
      {
        id: 'nt-queued',
        title: `Queued messages in a shared session`,
        how: `In a shared session busy with something long (a build), send a message: it should sit at the bottom as "YOU · QUEUED" with "Claude reads it when this step finishes", while the top line keeps saying what Claude is doing and adds "1 queued". When the step ends, it should become your message without the chat jumping. A message typed in the computer's terminal while Claude works should show as queued on the phone too. Queue a message from the phone, then press Up in the terminal: it should leave the chat and come back into the phone's message box. Optional: in a session Hypernova runs with no terminal (no terminal icon at the top; that only happens when shared terminals can't start), press Interrupt with one message queued: a notice should say it wasn't sent, and its text should go back in the box.`,
      },
      {
        id: 'nt-old',
        title: `Older sessions still work with the new features`,
        how: `Open a session that was started before this version (a long-running one). Replace and send should work there, and so should changing the mode.`,
      },
    ],
  },
  {
    title: `Other providers and usage limits`,
    items: [
      {
        id: 'pv-add',
        title: `An OpenRouter key or a custom provider can be added`,
        how: `Open Settings, then Providers. Add an OpenRouter key and a model (for example openai/gpt-5 or anthropic/claude-sonnet-4.5), or add a custom provider.`,
      },
      {
        id: 'pv-run',
        title: `A session on that provider answers and uses tools`,
        how: `Start a new session on that provider. It should answer and use tools.`,
      },
      {
        id: 'pv-balance',
        title: `The OpenRouter row shows the money left`,
        how: `Open Settings, then Providers. The OpenRouter row should end with the money left (like "$4.20 left"), or, for a key without a limit, with what was spent today (like "$1.10 today"). Save a new key: it should say "Key works · $… left".`,
      },
      {
        id: 'pv-auto',
        title: `At the usage limit, the session can continue by itself`,
        how: `Let a session reach its usage limit: it should show a card "Continues by itself at 2:00" with a "Don't" button. Don't should change it to "Back at 2:00" with "Continue automatically at 2:00", which turns going on by itself back on. In a shared terminal this works through Claude Code's own Esc or /rate-limit-options, so the terminal should agree with the card, also after Don't and then Continue automatically. When the computer slept through the reset (Claude Code shows "press enter to continue", or "continue" sits in the box), Continue on the phone should send it.`,
      },
      {
        id: 'pv-credits',
        title: `Running out of OpenRouter credit is shown`,
        how: `When OpenRouter has no credit left, the card should read "OpenRouter · out of credits" and "$0.00 left", with Add credits, Try again and Continue on your subscription. One notification should say so.`,
      },
    ],
  },
  {
    title: `Files, pages and previews`,
    items: [
      {
        id: 'af-files',
        title: `A session's files open in the app`,
        how: `Open a session's files from the folder icon at its top right, and from the "Files changed" strip. Open a picture and some code: both should open.`,
      },
      {
        id: 'af-html',
        title: `An HTML page the agent made opens in the app`,
        how: `Ask the agent for a small HTML page. It should open inside the app.`,
      },
      {
        id: 'af-dev',
        title: `A dev server's preview opens in the app`,
        how: `Have the agent start a dev server (Vite, for example). Tap "Open preview" on its localhost link: it should open in the app.`,
      },
    ],
  },
  {
    title: `Voice typing`,
    items: [
      {
        id: 'ph-voice-hold',
        title: `Holding the microphone types what you say`,
        how: `With a session's box empty, the microphone sits where Send would be. Hold it and speak: a capsule above should show the words as they settle (the newest dimmer), and rings around its mark should move with your voice. When you let go, the words should already be in the box, with Send one tap away. The first time, Android should ask for the microphone.`,
      },
      {
        id: 'ph-voice-free',
        title: `A tap on the microphone listens hands-free`,
        how: `Tap the microphone instead of holding it: it should keep listening hands-free (HANDS-FREE) with Cancel and Done. Done, the tick or Back should end it. Text you type into the box meanwhile should stay, and the spoken words should go after it.`,
      },
      {
        id: 'ph-voice-cancel',
        title: `Sliding away from the microphone cancels`,
        how: `Hold the microphone and slide your finger up and away: the capsule should turn red with LET GO TO CANCEL. Letting go there should add nothing to the box. Sliding back before letting go should keep listening.`,
      },
      {
        id: 'ph-voice-sheet',
        title: `Voice typing works in the New session sheet`,
        how: `In the New session sheet, the microphone should be at the end of the PROMPT line. Hold or tap it: the field should turn into the capsule, and the words should land in the field.`,
      },
      {
        id: 'ph-voice-more',
        title: `Holding Send adds spoken words after typed text`,
        how: `With text already in the box, hold Send for a moment: it should listen and add what you say after the text. A plain tap should still send. Sending at the very moment you let go should wait for the last words.`,
      },
    ],
  },
  {
    title: `Agent settings and overall feel`,
    items: [
      {
        id: 'as-mcp',
        title: `MCP servers: see, add, turn off, remove`,
        how: `Agents & providers → Claude Code → Settings → MCP servers. Tap one: it should say where it's defined, how it's set up with env names only, its status and its tools; tap a tool. Add a stdio one: it should show the whole command on a confirm. Turn it off and on, Reconnect, Remove, then Undo.`,
      },
      {
        id: 'as-plugins',
        title: `Plugins: see, install, turn off, uninstall`,
        how: `Agents & providers → Claude Code → Settings → Plugins. Tap one: it should say what it brings. Find and install one: it should show where it comes from on a confirm. Turn it off and on, then uninstall it.`,
      },
      {
        id: 'as-skills',
        title: `Skills: see where each is from, and change one`,
        how: `Agents & providers → Claude Code → Settings → Skills. Pick a folder under Seen from. Tap a skill: it should offer On, Name only, Only you and Off, each said in a line. Pick Off, then look at /skills in a new session there. A plugin's should say its plugin decides.`,
      },
      {
        id: 'as-env',
        title: `Environment variables: tick, add, delete`,
        how: `Agents & providers → Claude Code → Settings → Environment variables. Add a name with no value: it should appear with its switch on. Flip it, delete it, Undo. Add PATH: it should show the exact change on a confirm. Add IS_SANDBOX: it should refuse. A value named like a key should never show.`,
      },
      {
        id: 'as-json',
        title: `JSON mode: fold, edit, save`,
        how: `Agents & providers → Claude Code → Settings → JSON. A long file should open with its top level showing. Fold and unfold with the arrows, Collapse all, Expand all. Change the theme with a section folded and Save: check the file on the server has the folded part whole. Break the JSON: it should say the line and column and not save. Add a hook: it should list it on a confirm. A secret should show as hidden, and still be there after saving.`,
      },
      {
        id: 'as-edit',
        title: `An agent's settings can be changed, and put back`,
        how: `Agents & providers → Claude Code → Settings. Change Update channel, check ~/.claude/settings.json changed only that line, then Undo last change. Pick Auto for Starting permission mode: it should confirm. Bypass should not be offered. Do the same on Codex with Web search.`,
      },
      {
        id: 'all-look',
        title: `Nothing looks or feels wrong`,
        how: `Use the app all through. Note anything that looks or feels wrong anywhere: the design, motion, words, or how one screen leads to the next.`,
      },
      {
        id: 'all-speed',
        title: `The app is quick and easy on the battery`,
        how: `Scroll and open sessions: both should feel quick. After an hour of use, the phone's battery should be reasonable.`,
      },
    ],
  },
]
