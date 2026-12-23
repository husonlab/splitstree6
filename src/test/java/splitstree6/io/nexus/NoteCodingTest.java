/*
 *  NoteCodingTest.java Copyright (C) 2026 Daniel H. Huson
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

import jloda.util.progress.ProgressSilent;
import org.junit.jupiter.api.Test;
import splitstree6.algorithms.characters.characters2distances.HammingDistance;
import splitstree6.algorithms.distances.distances2trees.NeighborJoining;
import splitstree6.data.DistancesBlock;
import splitstree6.data.TreesBlock;
import splitstree6.data.parts.CharactersType;
import splitstree6.io.nexus.workflow.WorkflowNexusInput;
import splitstree6.io.nexus.workflow.WorkflowNexusOutput;
import splitstree6.workflow.Workflow;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static splitstree6.testing.TestUtils.*;

/**
 * the note on the input data (How to Cite, Edit Input), which is saved as a comment at the top of a document: whatever
 * the text, the document can be read back and the note is the text that was set
 */
public class NoteCodingTest {
	/**
	 * the note with which a document could not be opened again, 12.2026
	 */
	private static final String CITATION = "Meng-Hua Zhang, Ze-Long Nie, Regina A. Fairbanks, Jing Liu, Robert Literman, Gabriel Johnson, Sara Handy, Jun Wen. "
										   + "Phylogenomic insights into species relationships, reticulate evolution, and biogeographic diversification of the ginseng genus Panax (Araliaceae), "
										   + "with an emphasis on the diversification in the Himalayan-Hengduan Mountains[J]. J Syst Evol, 2025, 63(1): 99-114. Figure 2.";

	private static final List<String> NOTES = List.of(CITATION, CITATION + "\n", "plain note", "a]b", "a[b", "[", "]", "]]] [[[", "it's 'quoted' \"double\"", "a; b;", "end;",
			"END; [SPLITSTREE6]", "BEGIN TAXA;\nEND;", "line one\nline two", "one\n\nthree", "\nleading", "trailing\n", "trailing\n\n", "\n", "a\n!b", "!a", "!!a",
			"  indented\n\tand tab ", "M\u00fcller, \u017b\u00f3\u0142\u0107, \u65e5\u672c \u2013 dash, \ud83c\udf33", "Huson & Bryant", "&#93; &#10; &amp; &#", "back\\slash \\n", "cr\r\nlf",
			"]\n\n[\nx\n]\n\nBEGIN TAXA;", " ", "x\u00a0y\u007fz");

	private static Workflow workflow(String note) {
		var workflow = new Workflow(null);
		workflow.setupInputAndWorkingNodes(taxa(5), characters(CharactersType.DNA, "acgt", simulateSequences(5, 50, 0.05, 0, new Random(1))));
		var distances = workflow.newDataNode(new DistancesBlock());
		workflow.newAlgorithmNode(new HammingDistance(), workflow.getWorkingTaxaNode(), workflow.getWorkingDataNode(), distances);
		workflow.newAlgorithmNode(new NeighborJoining(), workflow.getWorkingTaxaNode(), distances, workflow.newDataNode(new TreesBlock()));
		workflow.getInputTaxaFilterNode().restart();
		workflow.getInputTaxaBlock().setComments(note);
		return workflow;
	}

	private static String save(Workflow workflow, boolean workflowOnly) throws IOException {
		var w = new StringWriter();
		new WorkflowNexusOutput().save(workflow, w, workflowOnly);
		return w.toString();
	}

	private static Workflow read(String text) throws IOException {
		var workflow = new Workflow(null);
		WorkflowNexusInput.input(new ProgressSilent(), workflow, new StringReader(text));
		return workflow;
	}

	/**
	 * decoding gives back the text, and the encoded text has nothing in it that the nexus parser loses or that ends
	 * a comment
	 */
	@Test
	void decodeGivesBackWhatWasEncoded() {
		for (var note : NOTES) {
			var encoded = NoteCoding.encode(note);
			assertEquals(note, NoteCoding.decode(encoded), note);
			assertFalse(encoded.contains("]") || encoded.contains("[") || encoded.contains("\n\n") || encoded.contains("\n!")
						|| encoded.startsWith("\n") || encoded.endsWith("\n"), encoded);
		}
		assertEquals("Huson & Bryant (2024); see p. 3", NoteCoding.encode("Huson & Bryant (2024); see p. 3"), "ordinary text is written as it is");
		assertNull(NoteCoding.encode(null));
		assertNull(NoteCoding.decode(null));
	}

	/**
	 * a document that is saved and read back has the note that was set, with and without the data. Before the fix,
	 * reading failed for every note that contains a ], with "any of 'begin beginblock' expected", and empty lines, a
	 * line break at the end, a ! at the start of a line and the characters 127 to 255 were lost
	 */
	@Test
	void anyNoteSurvivesSaveAndRead() throws IOException {
		for (var note : NOTES) {
			for (var workflowOnly : new boolean[]{false, true}) {
				var workflow = workflow(note);
				var back = read(save(workflow, workflowOnly));
				assertEquals(note, back.getInputTaxaBlock().getComments());
				assertEquals(workflow.getNumberOfDataNodes(), back.getNumberOfDataNodes(), note);
				assertEquals(workflow.getNumberOfAlgorithmNodes(), back.getNumberOfAlgorithmNodes(), note);
				assertEquals(note, read(save(back, workflowOnly)).getInputTaxaBlock().getComments(), "saved a second time");
			}
		}
		assertNull(read(save(workflow(null), false)).getInputTaxaBlock().getComments());
	}

	/**
	 * a document as version 6.11 wrote it, with the note as it is: one whose note has no ] is read as before, and
	 * one whose note has a ], which could not be opened, is read and has its note
	 */
	@Test
	void documentsOfEarlierVersions() throws IOException {
		for (var lineBreak : new String[]{"\n", "\r\n"}) {
			for (var workflowOnly : new boolean[]{false, true}) {
				var workflow = workflow("PLACEHOLDER");
				var saved = save(workflow, workflowOnly);
				assertTrue(saved.contains("\n[!PLACEHOLDER]\n"));

				var plain = "Huson & Bryant (2024)\nsecond line";
				var old = saved.replace("\n[!PLACEHOLDER]\n", "\n[!" + plain + "]\n").replace("\n", lineBreak);
				assertEquals(plain, read(old).getInputTaxaBlock().getComments());

				for (var note : List.of(CITATION, CITATION + "\n", "a]b", "]", "x [1], y [2]\nz [3]\n", "a]\n\nb")) {
					var damaged = saved.replace("\n[!PLACEHOLDER]\n", "\n[!" + note + "]\n").replace("\n", lineBreak);
					var back = read(damaged);
					assertEquals(note, back.getInputTaxaBlock().getComments());
					assertEquals(workflow.getNumberOfDataNodes(), back.getNumberOfDataNodes());
				}
			}
		}
	}
}
