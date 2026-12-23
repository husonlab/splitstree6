/*
 *  NoteCoding.java Copyright (C) 2026 Daniel H. Huson
 *
 *  (Some files contain contributions from other authors, who are then mentioned separately.)
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package splitstree6.io.nexus;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.regex.Pattern;

/**
 * the note on the input data (the comments of the input taxa block) is saved as a nexus comment <code>[!...]</code>.
 * The nexus parser ends a comment at the first <code>]</code> and drops empty lines, a line break at the start or end
 * and a <code>!</code> at the start of a line. So that any text can be saved and read back
 * unchanged, such characters are written as <code>&amp;#number;</code>, as in HTML, and so is the <code>&amp;</code> of any
 * <code>&amp;#</code> in the text.
 * Daniel Huson, 12.2026
 */
public class NoteCoding {
	private static final Pattern CODE = Pattern.compile("&#(\\d{1,7});");
	private static final Pattern BEGIN_TAXA = Pattern.compile("(?i)\\s*begin\\s+taxa\\s*;.*");
	private static final int MAX_HEADER_LENGTH = 4_000_000;

	/**
	 * encodes a note so that it can be written between <code>[!</code> and <code>]</code>
	 */
	public static String encode(String note) {
		if (note == null)
			return null;
		var buf = new StringBuilder(note.length() + 16);
		var last = note.length() - 1;
		for (var i = 0; i <= last; i++) {
			var ch = note.charAt(i);
			var code = switch (ch) {
				case '[', ']', '\r' -> true;
				case '\n' -> i == 0 || i == last || note.charAt(i + 1) == '\n';
				case '!' -> i > 0 && note.charAt(i - 1) == '\n';
				case '&' -> i < last && note.charAt(i + 1) == '#';
				default -> ch == 0;
			};
			if (code)
				buf.append("&#").append((int) ch).append(';');
			else
				buf.append(ch);
		}
		return buf.toString();
	}

	/**
	 * decodes a note that was written using {@link #encode(String)}. Text that contains no <code>&amp;#number;</code> is
	 * returned as is
	 */
	public static String decode(String text) {
		if (text == null || !text.contains("&#"))
			return text;
		var matcher = CODE.matcher(text);
		var buf = new StringBuilder(text.length());
		while (matcher.find()) {
			var value = Integer.parseInt(matcher.group(1));
			matcher.appendReplacement(buf, "");
			if (Character.isValidCodePoint(value))
				buf.appendCodePoint(value);
			else
				buf.append(matcher.group());
		}
		matcher.appendTail(buf);
		return buf.toString();
	}

	/**
	 * Version 6.11 and earlier wrote the note as is, and a SplitsTree6 file whose note contains a <code>]</code> could
	 * not be opened again. This returns a reader in which the note of such a file is encoded, and that otherwise
	 * delivers what the given reader delivers
	 */
	public static Reader repairNote(Reader reader) throws IOException {
		var br = (reader instanceof BufferedReader bufferedReader ? bufferedReader : new BufferedReader(reader));
		var buf = new StringBuilder();
		var endOfFirstBlock = -1; // end of the splitstree6 block
		var beginTaxa = -1;
		String line;
		while (beginTaxa == -1 && buf.length() < MAX_HEADER_LENGTH && (line = br.readLine()) != null) {
			if (endOfFirstBlock == -1) {
				if (line.trim().toLowerCase().startsWith("end;"))
					endOfFirstBlock = buf.length() + line.length();
			} else if (BEGIN_TAXA.matcher(line).matches())
				beginTaxa = buf.length();
			buf.append(line).append('\n');
		}
		final var header = (beginTaxa == -1 ? buf.toString() : repairNote(buf.toString(), endOfFirstBlock, beginTaxa));

		return new Reader() {
			private int pos = 0;

			@Override
			public int read() throws IOException {
				return pos < header.length() ? header.charAt(pos++) : br.read();
			}

			@Override
			public int read(char[] chars, int off, int len) throws IOException {
				if (pos < header.length()) {
					var n = Math.min(len, header.length() - pos);
					header.getChars(pos, pos + n, chars, off);
					pos += n;
					return n;
				} else
					return br.read(chars, off, len);
			}

			@Override
			public void close() throws IOException {
				br.close();
			}
		};
	}

	/**
	 * encodes the note in the text that precedes the first taxa block, if the note contains a <code>]</code>.
	 * What follows the note is either the taxa block or a comment <code>[...]</code> on a line of its own that has no
	 * square brackets inside (the methods text)
	 */
	private static String repairNote(String header, int endOfFirstBlock, int beginTaxa) {
		var start = header.indexOf("\n[!", endOfFirstBlock);
		if (start == -1 || start > beginTaxa)
			return header;
		start += 3;
		var firstClose = header.indexOf(']', start);
		if (firstClose == -1 || firstClose > beginTaxa)
			return header;
		var next = firstClose + 1;
		while (next < beginTaxa && Character.isWhitespace(header.charAt(next)))
			next++;
		if (next == beginTaxa || header.startsWith("[\n", next))
			return header; // the first ] ends the note, nothing to repair

		var end = lastNonWhitespace(header, start, beginTaxa);
		if (end == -1 || header.charAt(end) != ']')
			return header;
		var open = header.lastIndexOf('[', end);
		if (open > start && header.charAt(open - 1) == '\n' && header.charAt(open + 1) == '\n') { // the methods text
			var before = lastNonWhitespace(header, start, open);
			if (before != -1 && header.charAt(before) == ']')
				end = before;
		}
		return header.substring(0, start) + encode(header.substring(start, end)) + header.substring(end);
	}

	private static int lastNonWhitespace(String text, int from, int to) {
		for (var i = to - 1; i >= from; i--) {
			if (!Character.isWhitespace(text.charAt(i)))
				return i;
		}
		return -1;
	}
}
