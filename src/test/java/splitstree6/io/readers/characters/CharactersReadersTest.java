/*
 *  CharactersReadersTest.java Copyright (C) 2026 Daniel H. Huson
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
import jloda.util.progress.ProgressSilent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splitstree6.algorithms.characters.characters2distances.LogDet;
import splitstree6.data.CharactersBlock;
import splitstree6.data.TaxaBlock;
import splitstree6.data.parts.CharactersType;
import splitstree6.io.readers.ImportManager;
import splitstree6.workflow.Workflow;
import splitstree6.workflow.WorkflowDataLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static splitstree6.testing.TestUtils.*;

/**
 * reading sequences: which type, symbols and missing character a file is given
 */
public class CharactersReadersTest {
	/**
	 * what a reader finds out about the sequences
	 */
	private record Settings(CharactersType type, String symbols, char missing, char gap) {
		static Settings of(CharactersBlock characters) {
			return new Settings(characters.getDataType(), characters.getSymbols(), characters.getMissingCharacter(), characters.getGapCharacter());
		}
	}

	private static final Settings DNA_MISSING_N = new Settings(CharactersType.DNA, "acgt", 'n', '-');
	private static final Settings DNA_MISSING_QUESTION_MARK = new Settings(CharactersType.DNA, "acgt", '?', '-');
	private static final Settings DNA_N_AND_QUESTION_MARK = new Settings(CharactersType.DNAwithAmbiguityCodes, "acgnt", '?', '-');

	private static final String[] WITH_N = {"ACGTNACGTA", "ACGTAACGTT", "TCGTAACNTA", "TCGAAACGTA"};
	private static final String[] WITH_QUESTION_MARK = {"ACGT?ACGTA", "ACGTAACGTT", "TCGTAAC?TA", "TCGAAACGTA"};
	private static final String[] WITH_BOTH = {"ACGTNACGTA", "ACGTAACGTT", "TCGTAAC?TA", "TCGAAACGTA"};
	private static final String[] WITHOUT = {"ACGTTACGTA", "ACGTAACGTT", "TCGTAACGTA", "TCGAAACGTA"};

	/**
	 * the layouts of a file, each with the reader for it
	 */
	private enum Layout {
		fasta, sequential, wrapped, interleaved;

		CharactersReader newReader() {
			return this == fasta ? new FastAReader() : new PhylipReader();
		}

		String format(String... rows) {
			var buf = new StringBuilder();
			if (this != fasta)
				buf.append("%d %d%n".formatted(rows.length, rows[0].length()));
			if (this == interleaved) {
				for (var t = 0; t < rows.length; t++) buf.append("t%-9d%s%n".formatted(t + 1, rows[t].substring(0, 5)));
				buf.append("\n");
				for (var row : rows) buf.append(row.substring(5)).append("\n");
			} else for (var t = 0; t < rows.length; t++) {
				switch (this) {
					case fasta -> buf.append(">t%d%n%s%n".formatted(t + 1, rows[t]));
					case sequential -> buf.append("t%-9d%s%n".formatted(t + 1, rows[t]));
					default -> buf.append("t%-9d%s%n%s%n".formatted(t + 1, rows[t].substring(0, 5), rows[t].substring(5)));
				}
			}
			return buf.toString();
		}
	}

	private static CharactersBlock read(CharactersReader reader, Layout layout, String... rows) throws Exception {
		var taxa = new TaxaBlock();
		var characters = new CharactersBlock();
		reader.read(new ProgressSilent(), FileLineIterator.PREFIX_TO_INDICATE_TO_PARSE_FILENAME_STRING + layout.format(rows), taxa, characters);
		assertEquals(rows.length, taxa.getNtax());
		for (var t = 1; t <= rows.length; t++)
			assertEquals(rows[t - 1].toLowerCase(), new String(characters.getRow0(t - 1)), layout + ", sequence " + t);
		return characters;
	}

	/**
	 * N is the missing character of nucleotides without other codes, unless the file uses '?' for that
	 */
	@Test
	void typeSymbolsAndMissingCharacter() throws Exception {
		for (var layout : Layout.values()) {
			assertEquals(DNA_MISSING_N, Settings.of(read(layout.newReader(), layout, WITH_N)), layout.name());
			assertEquals(DNA_MISSING_QUESTION_MARK, Settings.of(read(layout.newReader(), layout, WITHOUT)), layout.name());
			assertEquals(DNA_N_AND_QUESTION_MARK, Settings.of(read(layout.newReader(), layout, WITH_BOTH)), layout.name());
		}
	}

	/**
	 * a '?' is the missing character and not a state. In a sequential Phylip file it was once one of the symbols
	 */
	@Test
	void aQuestionMarkIsNotASymbol() throws Exception {
		for (var layout : Layout.values())
			assertEquals(DNA_MISSING_QUESTION_MARK, Settings.of(read(layout.newReader(), layout, WITH_QUESTION_MARK)), layout.name());
	}

	/**
	 * LogDet has a row and a column for each symbol, and so differed between FastA and sequential Phylip
	 */
	@Test
	void logDetDoesNotDependOnTheLayoutOfTheFile() throws Exception {
		for (var rows : new String[][]{WITHOUT, WITH_N, WITH_QUESTION_MARK, WITH_BOTH}) {
			var expected = run(new LogDet(), read(new FastAReader(), Layout.fasta, rows)).getDistances();
			for (var layout : Layout.values())
				assertArrayEquals(expected, run(new LogDet(), read(layout.newReader(), layout, rows)).getDistances(), layout.name());
		}
	}

	/**
	 * what a file holds does not depend on the files read before it. A reader that had met a '?' once kept it as the
	 * missing character, and a later file with N was then read as DNAwithAmbiguityCodes, in which N is not missing
	 */
	@Test
	void aReaderRemembersNothing() throws Exception {
		for (var first : Layout.values()) {
			for (var second : Layout.values()) {
				if (first.newReader().getClass() == second.newReader().getClass()) {
					var reader = first.newReader();
					for (var i = 0; i < 2; i++) {
						assertEquals(DNA_MISSING_QUESTION_MARK, Settings.of(read(reader, first, WITH_QUESTION_MARK)), first + " then " + second);
						assertEquals(DNA_MISSING_N, Settings.of(read(reader, second, WITH_N)), first + " then " + second);
						assertEquals(DNA_N_AND_QUESTION_MARK, Settings.of(read(reader, second, WITH_BOTH)), first + " then " + second);
					}
				}
			}
		}
	}

	private static String msf(String header, String... rows) {
		var buf = new StringBuilder("!!%s_MULTIPLE_ALIGNMENT 1.0%n%n".formatted(header));
		for (var t = 0; t < rows.length; t++) buf.append("Name: t%d Len: %d%n".formatted(t + 1, rows[t].length()));
		buf.append("\n//\n\n");
		for (var t = 0; t < rows.length; t++) buf.append("t%d  %s%n".formatted(t + 1, rows[t]));
		return buf.toString();
	}

	private static String clustal(String... rows) {
		var buf = new StringBuilder("CLUSTAL W (1.83) multiple sequence alignment\n\n");
		for (var t = 0; t < rows.length; t++) buf.append("t%d  %s%n".formatted(t + 1, rows[t]));
		return buf.toString();
	}

	private static String[] mixedCase(String... rows) {
		var result = rows.clone();
		for (var t = 0; t < rows.length; t++)
			result[t] = rows[t].substring(0, 3 + t).toLowerCase() + rows[t].substring(3 + t);
		return result;
	}

	private static Settings settings(CharactersReader reader, String text, String... rows) throws Exception {
		var characters = new CharactersBlock();
		reader.read(new ProgressSilent(), FileLineIterator.PREFIX_TO_INDICATE_TO_PARSE_FILENAME_STRING + text, new TaxaBlock(), characters);
		assertEquals(rows.length, characters.getNtax());
		for (var t = 0; t < rows.length; t++)
			assertEquals(rows[t].toLowerCase(), new String(characters.getRow0(t)));
		return Settings.of(characters);
	}

	/**
	 * 'A' and 'a' are one state, and 'N' and 'n' are both missing. The Phylip, MSF and Clustal readers once had
	 * 'a' among the symbols twice, if both occurred, and then did not see that N is the only further symbol
	 */
	@Test
	void mixedCaseDoesNotMatter() throws Exception {
		for (var layout : Layout.values()) {
			assertEquals(DNA_MISSING_QUESTION_MARK, Settings.of(read(layout.newReader(), layout, mixedCase(WITHOUT))), layout.name());
			assertEquals(DNA_MISSING_QUESTION_MARK, Settings.of(read(layout.newReader(), layout, mixedCase(WITH_QUESTION_MARK))), layout.name());
			assertEquals(DNA_MISSING_N, Settings.of(read(layout.newReader(), layout, "acgtnACGTA", "ACGTAACGTT", "TCGTAacNta", "TCGAAACGTA")), layout.name());
			for (var rows : new String[][]{WITHOUT, WITH_QUESTION_MARK, WITH_BOTH}) {
				assertArrayEquals(run(new LogDet(), read(layout.newReader(), layout, rows)).getDistances(),
						run(new LogDet(), read(layout.newReader(), layout, mixedCase(rows))).getDistances(), layout.name());
			}
		}
		for (var rows : new String[][]{WITHOUT, mixedCase(WITHOUT)}) {
			assertEquals(DNA_MISSING_QUESTION_MARK, settings(new MSFReader(), msf("NA", rows), rows));
			assertEquals(DNA_MISSING_QUESTION_MARK, settings(new ClustalImporter(), clustal(rows), rows));
		}
		var withN = new String[]{"acgtnACGTA", "ACGTAACGTT", "TCGTAacNta", "TCGAAACGTA"};
		assertEquals(DNA_MISSING_N, settings(new MSFReader(), msf("NA", withN), withN));
		assertEquals(DNA_MISSING_N, settings(new ClustalImporter(), clustal(withN), withN));
		var protein = new String[]{"MKVLItgags", "mkvlVTGAGS", "MKILITGADS"};
		var proteinSettings = new Settings(CharactersType.Protein, "adgiklmstv", '?', '-');
		assertEquals(proteinSettings, settings(new MSFReader(), msf("AA", protein), protein));
		assertEquals(proteinSettings, settings(new ClustalImporter(), clustal(protein), protein));
		for (var layout : Layout.values())
			assertEquals(proteinSettings, Settings.of(read(layout.newReader(), layout, protein)), layout.name());
	}

	/**
	 * a missing character is recognised in either case, as the sequences are stored in lower case
	 */
	@Test
	void statesAreCollectedWithoutRegardToCase() {
		assertEquals("acgt", PhylipReader.computeStates(List.of("AcGt", "aCgT"), (char) 0, '-'));
		assertEquals("acgt", PhylipReader.computeStates(List.of("ACxGT-", "aXc-gt"), 'x', '-'));
		assertEquals("acgt", PhylipReader.computeStates(List.of("ACxGT-", "aXc-gt"), 'X', '-'));
		assertEquals("", PhylipReader.computeStates(List.of("--", "??"), '?', '-'));
	}

	/**
	 * a missing character that was set on the reader is used, and is still set after reading
	 */
	@Test
	void aMissingCharacterThatWasSetIsUsed() throws Exception {
		for (var layout : Layout.values()) {
			var reader = layout.newReader();
			reader.setMissing('x');
			for (var i = 0; i < 2; i++) {
				var characters = read(reader, layout, "acgtxacgta", "acgtaacgtt", "tcgtaacgta");
				assertEquals(new Settings(CharactersType.DNA, "acgt", 'x', '-'), Settings.of(characters), layout.name());
				assertEquals('x', reader.getMissing());
			}
			if (layout != Layout.fasta) // where a '?' is then refused
				assertEquals('x', read(reader, layout, WITH_QUESTION_MARK).getMissingCharacter(), layout.name());
		}
	}

	/**
	 * the program keeps one reader of each kind, and so a workflow that is run on several files, as from the command
	 * line, gave results that depended on the order of the files
	 */
	@Test
	void theOrderOfSeveralInputFilesDoesNotMatter(@TempDir Path directory) throws Exception {
		for (var layout : Layout.values()) {
			var suffix = (layout == Layout.fasta ? ".fasta" : ".phy");
			var withN = Files.writeString(directory.resolve(layout + "-n" + suffix), layout.format(WITH_N)).toString();
			var withQuestionMark = Files.writeString(directory.resolve(layout + "-q" + suffix), layout.format(WITH_QUESTION_MARK)).toString();
			assertEquals(layout.newReader().getClass(), ImportManager.getInstance().getReader(withN).getClass());
			for (var file : new String[]{withN, withQuestionMark, withN}) {
				var workflow = new Workflow(null);
				workflow.setupInputAndWorkingNodes(new TaxaBlock(), new CharactersBlock());
				WorkflowDataLoader.load(workflow, file, ImportManager.UNKNOWN_FORMAT);
				assertEquals(file.equals(withN) ? DNA_MISSING_N : DNA_MISSING_QUESTION_MARK, Settings.of((CharactersBlock) workflow.getInputDataNode().getDataBlock()), file);
			}
		}
	}
}
