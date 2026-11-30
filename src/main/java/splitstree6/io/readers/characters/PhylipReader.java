/*
 *  PhylipReader.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.io.readers.characters;

import jloda.util.FileLineIterator;
import jloda.util.NumberUtils;
import jloda.util.StringUtils;
import jloda.util.progress.ProgressListener;
import splitstree6.data.CharactersBlock;
import splitstree6.data.TaxaBlock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.TreeSet;

/**
 * phylip sequence import
 * Daniel Huson, 3.2020
 */
public class PhylipReader extends CharactersReader {
	public PhylipReader() {
		setFileExtensions("phy", "phylip");
	}

	@Override
	public void read(ProgressListener progress, String fileName, TaxaBlock taxaBlock, CharactersBlock characters) throws IOException {
		int nTax = -1;
		int nChar = -1;
		var interleaved = false;

		try (FileLineIterator it = new FileLineIterator(fileName)) {
			var hasEmptyLine = false;
			progress.setMaximum(it.getMaximumProgress());
			progress.setProgress(0);
			var countNonEmptyLines = 0;

			for (var line : it.lines()) {
				if (!line.isBlank()) {
					if (nTax == -1) {
						try {
							var tokens = line.trim().split("\\s+");
							nTax = Integer.parseInt(tokens[0]);
							nChar = Integer.parseInt(tokens[1]);
							//taxa.setNtax(nTax);
						} catch (Exception ex) {
							throw new IOException("Failed to read number of taxa and characters");
						}
					}
					countNonEmptyLines++;
					if (hasEmptyLine && countNonEmptyLines > nTax + 1) {
						interleaved = true;
						break;
					}
				} else {
					if (countNonEmptyLines == nTax + 1)
						hasEmptyLine = true;
				}
				progress.setProgress(it.getProgress());
			}
		}

		if (!interleaved) {
			try (var it = new FileLineIterator(fileName, progress)) {
				var first = true;

				var taxaSet = new HashSet<String>();
				var taxonNames = new ArrayList<String>();
				var sequences = new ArrayList<String>();
				String taxonName = null;
				var sequenceBuffer = new StringBuilder();

				for (var line : it.lines()) {
					if (!line.isBlank()) {
						if (first) {
							first = false;
							try {
								var tokens = line.trim().split("\\s+");
								nTax = Integer.parseInt(tokens[0]);
								nChar = Integer.parseInt(tokens[1]);
								//taxa.setNtax(nTax);
							} catch (Exception ex) {
								throw new IOException("Failed to read number of taxa and characters");
							}
						} else {
							if (taxonName == null) {
								var labelLength = 10;
								var seqStart = 10;
								if (StringUtils.countOccurrences(line, '\t') == 1) {
									labelLength = line.indexOf('\t');
									seqStart = labelLength + 1;
								} else if (containsSingleRunOfSpaces(line)) {
									labelLength = line.indexOf(" ");
									seqStart = line.lastIndexOf(" ") + 1;
								}
								taxonName = StringUtils.getUniqueName(line.substring(0, labelLength).trim(), taxaSet);
								taxaSet.add(taxonName);
								var sequence = line.substring(seqStart).replaceAll("\\s+", "");
								sequenceBuffer.setLength(0);
								sequenceBuffer.append(sequence);
							} else
								sequenceBuffer.append(line.replaceAll("\\s+", ""));
							if (sequenceBuffer.length() == nChar) {
								sequences.add(sequenceBuffer.toString());
								sequenceBuffer.setLength(0);
								taxonNames.add(taxonName);
								taxonName = null;
							}
						}
					}
				}
				if (!sequenceBuffer.isEmpty()) {
					taxonNames.add(taxonName);
					sequences.add(sequenceBuffer.toString());
					sequenceBuffer.setLength(0);
				}
				if (taxonNames.size() != nTax) {
					throw new IOException(String.format("Expected %d taxa, found: %d", nTax, taxonNames.size()));
				}
				taxaBlock.addTaxaByNames(taxonNames);
				characters.setDimension(nTax, nChar);

				var missing = determineMissing(sequences);
				var states = computeStates(sequences, missing, getGap());
				characters.setGapCharacter(getGap());
				characters.setDataTypeAndSymbolsFromStates(states, missing);

				for (int i = 0; i < sequences.size(); i++) {
					var seq = sequences.get(i);
					if (seq.length() != nChar)
						throw new IOException(String.format("Sequence %d: expected %d characters, found: %d", (i + 1), nChar, seq.length()));

					for (int j = 0; j < seq.length(); j++) {
						var ch = seq.charAt(j);
						if (Character.isWhitespace(ch))
							throw new IOException(String.format("Sequence %d contains whitespace: %100s", (i + 1), seq));
						characters.set(i + 1, j + 1, seq.charAt(j));
					}
				}
			}
		} else // interleaved
		{
			try (var it = new FileLineIterator(fileName, progress)) {
				var taxaSet = new HashSet<String>();
				var taxonNames = new ArrayList<String>();
				var sequenceBuffers = new ArrayList<StringBuilder>();

				int which = 0;

				var first = true;

				for (var line : it.lines()) {
					if (!line.isBlank()) {
						if (first) {
							first = false;
							try {
								var tokens = line.trim().split("\\s+");
								nTax = Integer.parseInt(tokens[0]);
								nChar = Integer.parseInt(tokens[1]);
							} catch (Exception ex) {
								throw new IOException("Failed to read number of taxa and characters");
							}
							continue;
						} else if (taxonNames.size() < nTax) {
							var labelLength = 10;
							var seqStart = 10;
							if (StringUtils.countOccurrences(line, '\t') == 1) {
								labelLength = line.indexOf('\t');
								seqStart = labelLength + 1;
							} else if (containsSingleRunOfSpaces(line)) {
								labelLength = line.indexOf(" ");
								seqStart = line.lastIndexOf(" ") + 1;
							}
							var taxonName = StringUtils.getUniqueName(line.substring(0, labelLength).trim(), taxaSet);
							taxaSet.add(taxonName);
							taxonNames.add(taxonName);
							sequenceBuffers.add(new StringBuilder());
							sequenceBuffers.get(which).append(line.substring(seqStart).replaceAll("\\s+", ""));
						} else if (line.startsWith(taxonNames.get(which))) {
							sequenceBuffers.get(which).append(line.substring(10).replaceAll("\\s+", ""));
						} else
							sequenceBuffers.get(which).append(line.replaceAll("\\s+", ""));
						if (++which == nTax)
							which = 0;
					}
				}
				taxaBlock.addTaxaByNames(taxonNames);
				var sequences = new ArrayList<String>();
				for (var buf : sequenceBuffers) {
					sequences.add(buf.toString());
				}
				characters.setDimension(nTax, nChar);

				var missing = determineMissing(sequences);
				var states = computeStates(sequences, missing, getGap());
				characters.setGapCharacter(getGap());
				characters.setDataTypeAndSymbolsFromStates(states, missing);

				for (var i = 0; i < sequences.size(); i++) {
					var seq = sequences.get(i);
					for (var j = 0; j < seq.length(); j++)
						characters.set(i + 1, j + 1, seq.charAt(j));
				}
			}
		}
	}

	/**
	 * determines the missing character of a file. The result is not set on the reader, which is used for several files
	 *
	 * @return the missing character set on the reader, or otherwise '?', if it occurs, and 0, if not
	 */
	private char determineMissing(Collection<String> sequences) {
		return getMissing() == 0 && sequences.stream().anyMatch(s -> s.contains("?")) ? '?' : getMissing();
	}

	private static boolean containsSingleRunOfSpaces(String line) {
		var state = 0; // 0: before, 1: during, 2: after run of spaces
		for (var i = 0; i < line.length(); i++) {
			if (line.charAt(i) == ' ') {
				if (state == 0) {
					state = 1;
				} else if (state == 2)
					return false; // multiple runs
			} else {
				if (state == 1)
					state = 2;
			}
		}
		return state == 2;
	}

	@Override
	public boolean accepts(String fileName) {
		if (!super.accepts(fileName))
			return false;
		return acceptsFile(fileName);
	}

	public boolean acceptsFirstLine(String text) {
		var line = StringUtils.getFirstLine(text);
		var tokens = line.trim().split("\\s+");
		return tokens.length == 2 && NumberUtils.isInteger(tokens[0]) && NumberUtils.isInteger(tokens[1]);
	}

	/**
	 * collects the states that occur in sequences, in lower case, as that is how sequences are stored
	 *
	 * @return the states in alphabetical order
	 */
	public static String computeStates(Collection<String> sequences, char missing, char gap) {
		var stateSet = new TreeSet<Character>();
		for (var seq : sequences) {
			for (var i = 0; i < seq.length(); i++) {
				var ch = Character.toLowerCase(seq.charAt(i));
				if (ch != Character.toLowerCase(missing) && ch != gap) {
					stateSet.add(ch);
				}
			}
		}
		return StringUtils.toString(stateSet, "");
	}
}

