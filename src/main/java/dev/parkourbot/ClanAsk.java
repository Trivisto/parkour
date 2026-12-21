package dev.parkourbot;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Spots players who are looking for a clan. No Minecraft in here, so it can be tested on a saved chat log. */
final class ClanAsk {
	private static final Pattern PLAYER_LINE = Pattern.compile("(?:^|[^A-Za-z0-9_])([A-Za-z0-9_]{3,16})(?: +\u21e8 |> )(.*)$");
	// Taken from what players really write in chat: "which clan has totem farm?", "what clan can i join", "any clan with kits"
	private static final Pattern ASKS = Pattern.compile("\\b(?:which|what|wich|whats|what's) (?:is )?(?:the )?(?:a )?(?:best |good |gud )*clan\\b.*\\b(?:joi+n+|has|have|best|good)\\b"
			+ "|\\b(?:what|whats|what's|which|who)\\b.{0,12}\\b(?:best|good|gud) clan\\b"
			+ "|\\b(?:which|what|wich) clan (?:should|can|do) i\\b"
			+ "|\\b(?:need|want|looking for|lf|searching for)(?: to join| to find| me)?(?: a| any)(?: good| gud| new)? clan\\b"
			+ "|\\bcan (?:i|someone).{0,12}join.{0,6}\\b(?:a|any) clan\\b"
			+ "|\\bany(?: good| gud)? clan (?:with|that|has|to join|i can)\\b|\\bgive me a clan\\b");
	private static final Pattern NOT_ASKING = Pattern.compile("/c(?:lan)? ?join|\\b(?:my|our) clan\\b|every ?one|\\ball\\b.*join|clan name|clan chat|for my\\b|\\bgiveaway");

	/** The name of the player who asks for a clan in this chat line. Null if nobody does, or if it's us or a clanmate. */
	static String who(String line, String ourClan, String me) {
		Matcher m = PLAYER_LINE.matcher(line);
		if (!m.find() || m.group(1).equals("Clan") || m.group(1).equalsIgnoreCase(me)) return null;
		String msg = m.group(2).toLowerCase(Locale.ROOT);
		if (!msg.contains("clan") || !ASKS.matcher(msg).find() || NOT_ASKING.matcher(msg).find()) return null;
		return line.substring(0, m.start(1)).toLowerCase(Locale.ROOT).contains(ourClan.toLowerCase(Locale.ROOT)) ? null : m.group(1);
	}

	/** Try it on a chat log: prints everyone it would answer. */
	public static void main(String[] a) throws java.io.IOException {
		int n = 0;
		for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(a[0]))) {
			int c = l.indexOf("[CHAT] ");
			String w = c < 0 ? null : who(l.substring(c + 7), a[1], a[2]);
			if (w == null) continue;
			n++;
			System.out.println(w + " | " + l.substring(l.indexOf('\u21e8') + 1).trim());
		}
		System.out.println(n + " lines");
	}
}
