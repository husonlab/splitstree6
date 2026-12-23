/*
 *  WorkflowNexusInput.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.io.nexus.workflow;

import splitstree6.utils.Warnings;
import javafx.application.Platform;
import jloda.fx.util.AService;
import jloda.fx.util.ProgramProperties;
import jloda.fx.window.NotificationManager;
import jloda.util.Basic;
import jloda.util.FileUtils;
import jloda.util.IOExceptionWithLineNumber;
import jloda.util.Pair;
import jloda.util.parse.NexusStreamParser;
import jloda.util.progress.ProgressListener;
import splitstree6.algorithms.characters.characters2distances.ProteinMLDistance;
import splitstree6.algorithms.taxa.taxa2taxa.TaxaFilter;
import splitstree6.data.*;
import splitstree6.io.nexus.AlgorithmNexusInput;
import splitstree6.io.nexus.NexusExporter;
import splitstree6.io.nexus.NoteCoding;
import splitstree6.io.nexus.SplitsTree6NexusInput;
import splitstree6.io.nexus.TaxaNexusInput;
import splitstree6.main.AppProfile;
import splitstree6.tabs.inputeditor.InputEditorTab;
import splitstree6.view.inputeditor.InputEditorView;
import splitstree6.window.MainWindow;
import splitstree6.workflow.*;

import java.io.*;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * imports a file in SplitsTree6 nexus input format
 * Daniel Huson, 10.2021
 */
public class WorkflowNexusInput {
	public static final String WORKFLOW_FILE_SUFFIX = ".wflow6";

	public static boolean isApplicable(String fileName) {
		try (var reader = new FileReader(fileName)) {
			return isApplicable(reader);
		} catch (IOException ex) {
			return false;
		}
	}

	/**
	 * does the reader provide a SplitsTree6 document? Consumes the beginning of the reader
	 */
	public static boolean isApplicable(Reader reader) {
		try (NexusStreamParser np = new NexusStreamParser(reader)) {
			if (np.peekMatchIgnoreCase("#nexus")) {
				np.matchIgnoreCase("#nexus");
				return np.peekMatchBeginBlock(SplitsTree6Block.BLOCK_NAME);
			}
		} catch (IOException ex) {
			return false;
		}
		return false;
	}

	public static void open(MainWindow mainWindow, String fileName, Consumer<Throwable> exceptionHandler, Runnable runOnSuccess) {
		open(mainWindow, fileName, () -> new FileReader(fileName), exceptionHandler, runOnSuccess);
	}

	/**
	 * opens a document that is supplied by a reader rather than read from the named file, e.g. a bundled example.
	 * The file name is used to name the document and to decide whether it is a workflow-only file; it need not exist
	 *
	 * @param readerSupplier supplies a fresh reader on the document
	 */
	public static void open(MainWindow mainWindow, String fileName, Callable<Reader> readerSupplier, Consumer<Throwable> exceptionHandler, Runnable runOnSuccess) {
		// Workflow-only files (.wflow6) are a SplitsTree6 power-user feature;
		// host applications that are extensions of SplitsTree6 don't support them.
		if (isWorkflowFile(fileName) && AppProfile.getProfile().isExtension()) {
			NotificationManager.showError(
					"Workflow files are not supported in " +
					AppProfile.getProfile().getName() +
					".\nPlease open a data file (characters, distances, or .stree6) instead.");
			return;
		}
		var workflow = mainWindow.getWorkflow();
		workflow.clear();
		mainWindow.getPresenter().getSplitPanePresenter().ensureTreeViewIsOpen(false);

		var newWorkflow = new Workflow(mainWindow);

		{
			var inputWorkFlow = newWorkflow;
			var service = new AService<Workflow>(mainWindow.getController().getBottomFlowPane());
			service.setCallable(() -> {
				Warnings.setWindow(mainWindow.getStage()); // warnings that arise while reading are shown in this window
				try (var reader = new BufferedReader(readerSupplier.call())) {
					input(service.getProgressListener(), inputWorkFlow, reader);
				} finally {
					Warnings.clearWindow();
				}
				return inputWorkFlow;
			});
			service.setOnSucceeded(e -> {
				var resultWorkflow = service.getValue();
				mainWindow.setFileName(fileName);
				NotificationManager.showInformation("Loaded file: " + (ProgramProperties.isDesktop() ? fileName : FileUtils.getFileNameWithoutPath(fileName)) + ", workflow nodes: " + resultWorkflow.size());
				workflow.shallowCopy(resultWorkflow);

				if (!isWorkflowFile(fileName)) {
					for (var node : workflow.algorithmNodes()) {
						if (((AlgorithmNode) node).getAlgorithm().getToClass() == ViewBlock.class) {
							node.restart();
						}
					}
					// Profile may want to discard and rebuild this workflow
					if (splitstree6.main.AppProfile.getProfile().shouldReplaceWorkflow(workflow)) {
						if (!rebuildAroundInput(mainWindow, fileName, exceptionHandler))
							return;   // failure already reported
					}
					if (runOnSuccess != null)
						runOnSuccess.run();
				} else {
					NotificationManager.showInformation("Workflow loaded, now use the File-> Replace Data... menu item to load data");
				}
			});

			service.setOnFailed(e -> {
				// Try to salvage: if we have taxa + an input data block, rebuild from those.
				var taxa = newWorkflow.getInputTaxaBlock();
				var data = (DataBlock) newWorkflow.getInputDataBlock();
				if (taxa != null && taxa.size() > 0 && data != null) {
					if (splitstree6.main.AppProfile.getProfile().shouldReplaceWorkflow(newWorkflow)) {
						// The profile would have replaced the workflow anyway — try the rebuild.
						if (rebuildAroundInput(mainWindow, fileName, exceptionHandler)) {
							if (runOnSuccess != null)
								runOnSuccess.run();
							return;
						}
					}
					// Default fallback: open in the input editor
					mainWindow.setFileName(fileName);
					mainWindow.getPresenter().showInputEditor();
					if (mainWindow.getTabByClass(InputEditorTab.class) instanceof InputEditorTab editorTab) {
						try {
							var w = new StringWriter();
							(new NexusExporter()).export(w, taxa, data);
							Platform.runLater(() -> {
								if (editorTab.getView() instanceof InputEditorView view) {
									view.replaceText("#nexus\n\n" + w.toString());
								}
							});
						} catch (IOException ignored) {
						}
					}
				} else {
					if (exceptionHandler != null) {
						if (AppProfile.getProfile().isExtension())
							exceptionHandler.accept(new IOException(AppProfile.getProfile().getName() + ": File not suitable: " + FileUtils.getFileNameWithoutPath(fileName)));
						else
							exceptionHandler.accept(service.getException());
					} else
						NotificationManager.showError("Open file failed : " + service.getException());
				}
			});
			service.setOnCancelled(e -> NotificationManager.showError("Open file : canceled"));
			service.start();
		}
		if (fileName.endsWith(".stree6"))
			mainWindow.setHasSplitsTree6File(true);
		mainWindow.setFileName(fileName);
	}

	/**
	 * input a work flow from a reader
	 */
	public static void input(ProgressListener progress, Workflow workflow, Reader reader) throws IOException {
		try (NexusStreamParser np = new NexusStreamParser(NoteCoding.repairNote(reader))) {
			np.setCollectAllComments(false);
			np.setCollectAllCommentsWithExclamationMark(true);
			np.matchIgnoreCase("#nexus");

			final SplitsTree6Block splitsTree6Block = new SplitsTree6Block();
			(new SplitsTree6NexusInput()).parse(np, splitsTree6Block);
			// todo: check input based on splitsTree6Block

			final NexusDataBlockInput dataInput = new NexusDataBlockInput();

			var inputTaxaBlock = dataInput.parse(np);
			TaxaNexusInput.captureComments(np, inputTaxaBlock);

			if (np.peekMatchBeginBlock("traits")) {
				inputTaxaBlock.setTraitsBlock((TraitsBlock) dataInput.parse(np, inputTaxaBlock));
			}

			if (np.peekMatchBeginBlock("sets")) {
				inputTaxaBlock.setSetsBlock((SetsBlock) dataInput.parse(np, inputTaxaBlock));
			}

			var taxaFilter = (new AlgorithmNexusInput()).parse(np);
			if (!(taxaFilter instanceof TaxaFilter))
				throw new IOExceptionWithLineNumber("Expected TaxaFilter", np.lineno());
			var workingTaxaBlock = dataInput.parse(np);
			workingTaxaBlock.overwriteTaxa(inputTaxaBlock);
			if (np.peekMatchBeginBlock("traits")) {
				workingTaxaBlock.setTraitsBlock((TraitsBlock) dataInput.parse(np, workingTaxaBlock));
			}
			if (np.peekMatchBeginBlock("sets")) {
				workingTaxaBlock.setSetsBlock((SetsBlock) dataInput.parse(np, workingTaxaBlock));
			}
			var workingTaxaTitle = dataInput.getTitle();
			var inputDataBlock = dataInput.parse(np, inputTaxaBlock);
			var dataTaxaFilter = (new AlgorithmNexusInput()).parse(np);
			if (!(dataTaxaFilter instanceof DataTaxaFilter))
				throw new IOExceptionWithLineNumber("Expected DataTaxaFilter", np.lineno());
			if (dataTaxaFilter.getFromClass() != inputDataBlock.getClass())
				throw new IOExceptionWithLineNumber("Input data and DataTaxaFilter of incompatible types", np.lineno());
			var workingDataBlock = dataInput.parse(np, workingTaxaBlock);
			var workingDataTitle = dataInput.getTitle();
			if (dataTaxaFilter.getToClass() != workingDataBlock.getClass())
				throw new IOExceptionWithLineNumber("Working data and DataTaxaFilter of incompatible types", np.lineno());

			workflow.setupInputAndWorkingNodes(new SourceBlock(), inputTaxaBlock, (TaxaFilter) taxaFilter, workingTaxaBlock, inputDataBlock, (DataTaxaFilter) dataTaxaFilter, workingDataBlock);

			final var titleNodeMap = new HashMap<String, DataNode>();
			titleNodeMap.put(workingTaxaTitle, workflow.getWorkingTaxaNode());
			titleNodeMap.put(workingDataTitle, workflow.getWorkingDataNode());

			// Algorithms are keyed by title so that a data block's LINK can locate its parent algorithm.
			// A well-formed workflow uses unique titles, but if a file accidentally holds several algorithms
			// with the same title we must NOT collapse them onto a single shared Algorithm instance: that
			// leaves several workflow nodes pointing at one stateful algorithm object, which then clear and
			// corrupt each other's output when they recompute in parallel (leaving downstream views empty).
			// Instead keep the algorithms per title in file order and hand each linking data node its own
			// instance. The writer emits an algorithm and its output data node in the same (BFS) order, so
			// consuming them in FIFO order also restores the correct algorithm-to-output pairing.
			final var title2algorithmsAndLinks = new HashMap<String, ArrayDeque<Pair<Algorithm, String>>>();

			while (np.peekMatchIgnoreCase("begin")) {
				if (np.peekMatchBeginBlock("algorithm")) {
					final AlgorithmNexusInput algorithmInput = new AlgorithmNexusInput();
					final Algorithm algorithm = algorithmInput.parse(np);
					final var title = algorithmInput.getTitle();
					final var queue = title2algorithmsAndLinks.computeIfAbsent(title, k -> new ArrayDeque<>());
					if (!queue.isEmpty())
						Warnings.show("duplicate algorithm title '" + title + "' in workflow (line " + np.lineno() + "): giving each linked output its own algorithm instance");
					queue.add(new Pair<>(algorithm, algorithmInput.getLink().getSecond()));
				} else {
					final DataBlock newDataBlock = dataInput.parse(np, workingTaxaBlock);
					/*
					if (dataBlock instanceof TraitsBlock)
						taxaBlock.setTraitsBlock((TraitsBlock) dataBlock);

					 */
					final DataNode newDataNode = workflow.newDataNode(newDataBlock);
					if (dataInput.getLink() != null) {
						final var linkTitle = dataInput.getLink().getSecond();
						final var queue = title2algorithmsAndLinks.get(linkTitle);
						if (queue == null || queue.isEmpty())
							throw new IOExceptionWithLineNumber("Workflow references unknown or already-used algorithm: '" + linkTitle + "'", np.lineno());
						final var algorithmAndLink = queue.poll();
						final Algorithm algorithm = algorithmAndLink.getFirst();
						final DataNode parentDataNode = titleNodeMap.get(algorithmAndLink.getSecond());
						workflow.newAlgorithmNode(algorithm, workflow.getWorkingTaxaNode(), parentDataNode, newDataNode);
						warnIfResultsAreOutdated(splitsTree6Block.getOptionVersion(), algorithm, parentDataNode);
					}
					titleNodeMap.put(dataInput.getTitle(), newDataNode);
				}
				progress.setProgress(np.lineno());
			}
		} catch (Exception ex) {
			Basic.caught(ex);
			throw ex;
		}
	}


	/**
	 * Rule for files written by earlier versions: up to version 6.10.0, Protein ML distances were computed with the
	 * amino acids in the wrong order whenever the symbols of the alignment were not in the order used by the
	 * substitution models, which was the case for all alignments read from FASTA, phylip, Clustal, MSF or Stockholm.
	 * Such a file holds the distances, and everything computed from them, as they were computed then. We recognize
	 * the case by the version that wrote the file and by the order of the symbols, and say so; running the
	 * algorithm again gives the correct result.
	 */
	private static void warnIfResultsAreOutdated(String programVersion, Algorithm algorithm, DataNode parentDataNode) {
		if (algorithm instanceof ProteinMLDistance && parentDataNode != null && parentDataNode.getDataBlock() instanceof CharactersBlock characters
			&& isOlderThan(programVersion, 6, 10, 1) && !characters.getStateSymbols().equalsIgnoreCase("arndcqeghilkmfpstwyv")) {
			Warnings.show("This file was written by an earlier version of the program, in which Protein ML Distance "
											+ "gave incorrect distances for this alignment (amino acids in the order '" + characters.getStateSymbols() + "').\n"
											+ "The distances, and all results computed from them, are shown as stored. Run Protein ML Distance again to update them.");
		}
	}

	/**
	 * is the given program description, such as 'SplitsTree App (version 6.3.23, built 4 Jun 2024)', that of a
	 * version older than the given one? False if no version number can be found
	 */
	static boolean isOlderThan(String programVersion, int major, int minor, int patch) {
		var matcher = java.util.regex.Pattern.compile("version\\s+(\\d+)\\.(\\d+)\\.(\\d+)").matcher(programVersion == null ? "" : programVersion);
		if (!matcher.find())
			return false;
		var numbers = new int[]{Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3))};
		var given = new int[]{major, minor, patch};
		for (var i = 0; i < 3; i++) {
			if (numbers[i] != given[i])
				return numbers[i] < given[i];
		}
		return false;
	}

	private static boolean isWorkflowFile(String inputFile) {
		return inputFile.toLowerCase().endsWith(WORKFLOW_FILE_SUFFIX) || inputFile.toLowerCase().endsWith(WORKFLOW_FILE_SUFFIX + ".gz");
	}

	/**
	 * Inspect the working data block; if it's a CharactersBlock or DistancesBlock,
	 * tear down any current pipeline and rebuild via WorkflowSetup (which invokes
	 * the host profile's setupWorkflow). Returns true on success, false if the
	 * file's contents are not salvageable for this profile (an error is shown).
	 */
	private static boolean rebuildAroundInput(MainWindow mainWindow, String fileName,
											  Consumer<Throwable> exceptionHandler) {
		var workflow = mainWindow.getWorkflow();
		var working = workflow.getWorkingDataNode();
		Class<? extends DataBlock> inputType = null;
		if (working != null) {
			var block = working.getDataBlock();
			if (block instanceof DistancesBlock) inputType = DistancesBlock.class;
			else if (block instanceof CharactersBlock) inputType = CharactersBlock.class;
		}
		if (inputType == null) {
			NotificationManager.showError(
					"File does not contain distances or characters — cannot open in " +
					splitstree6.main.AppProfile.getProfile().getName());
			workflow.clear();
			mainWindow.setFileName("");
			mainWindow.setDirty(false);
			return false;
		}
		splitstree6.workflow.WorkflowSetup.apply(fileName, workflow, exceptionHandler, null, inputType);
		mainWindow.setDirty(false);
		return true;
	}
}
