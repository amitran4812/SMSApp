# SMS Hub: setup (about 5 minutes)

SMS Hub is a full SMS app with two sections:
- **Conversations**: all your normal chats (SMS and picture/group MMS).
- **OTP**: one-time passwords, with a big Copy button. Each OTP is deleted automatically 24 hours after it arrives.
Auto-forwarding of Pluxee/Sodexo OTPs to your brother is built in (menu > Auto-forward OTPs).

## Install
1. **Uninstall the old "OTP Forwarder" app first** (it was signed differently, so Android won't update it in place).
   You'll pick your brother's contact again in step 6.
2. Copy `SMS-Hub.apk` to your phone and open it. Allow "Install unknown apps" if asked.
   If Play Protect warns, tap "More details" > "Install anyway".

## Make it your SMS app
3. Open **SMS Hub**. It asks to become your default SMS app: tap **SMS Hub** > **Set as default**.
   - If nothing happens (Android 13+ "restricted setting"): Settings > Apps > SMS Hub > ⋮ (top right) >
     **Allow restricted settings**, then open SMS Hub again and tap **Set as default SMS app**.
4. Allow Contacts, Phone and Notifications when asked (names, dual-SIM choice, message alerts).
5. Settings > Apps > SMS Hub > Battery > **Unrestricted**. On Xiaomi/Redmi/Poco/Realme/Oppo/Vivo also turn on **Autostart**.

## Turn auto-forwarding back on
6. Menu (⋮) > **Auto-forward OTPs** > Pick contact (your brother) > switch on > Save > Send a test message.

## What you get
- Conversations list with unread counts, pin to top, archive, mute, block, delete, mark read/unread (long-press a chat).
- Chats with delivery status (Sending / Sent / Delivered / Not sent, tap to retry), clickable links and numbers,
  date separators, dual-SIM picker, character counter, drafts kept per chat.
- Send pictures (＋ button) and group messages (Start chat > Create group); receive picture and group messages.
- Schedule a message: type it, then **press and hold Send**.
- Long-press a message: Copy, Copy code, Forward, Share, Star, Details, Delete. Starred messages: menu > Starred.
- Search all messages and people (🔍), Archived chats, Blocked numbers, Mark all as read, light and dark theme.
- Notifications with **Reply** and **Mark as read**; OTP notifications have **Copy code**.
- "Reply with message" when you decline a call, and the Message button in Contacts opens SMS Hub.
- OTP section: tap an OTP for the full text, **Keep** (stop auto-delete), **Delete now** or open its chat.
  Settings can also clear older OTPs that were already on the phone (asks first).

## Good to know
- Your existing messages stay. They live in the phone's shared message store, so SMS Hub shows them, and
  switching back to Google Messages later (Settings > Default SMS app) shows them there too.
- **RCS chat (Google's "Chat features") is not available to any app other than Google Messages.** While SMS Hub
  is default, those contacts reach you by normal SMS instead. WhatsApp etc. are unaffected.
- Only messages SMS Hub recognises as OTPs are auto-deleted (codes of 4 to 8 digits next to words like OTP,
  code, verification, password). Bank debit/credit alerts without a code stay in Conversations.
- Picture messages need mobile data on.
