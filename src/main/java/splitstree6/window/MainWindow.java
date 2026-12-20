/*
 *  MainWindow.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.window;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import jloda.fx.icons.MaterialIcons;
import jloda.fx.selection.SelectionModel;
import jloda.fx.selection.SetSelectionModel;
import jloda.fx.undo.UndoManager;
import jloda.fx.util.BasicFX;
import jloda.fx.util.MemoryUsage;
import jloda.fx.util.ProgramProperties;
import jloda.fx.util.StatementFilter;
import jloda.fx.window.IMainWindow;
import jloda.fx.window.SetupWindowMenu;
import jloda.util.Basic;
import jloda.util.FileUtils;
import jloda.util.Single;
import splitstree6.cite.ExtractMethodsText;
import splitstree6.data.TaxaBlock;
import splitstree6.data.ViewBlock;
import splitstree6.data.parts.Taxon;
import splitstree6.tabs.IDisplayTab;
import splitstree6.tabs.displaytext.DisplayTextTab;
import splitstree6.tabs.displaytext.InputNoteEditor;
import splitstree6.tabs.inputeditor.InputEditorTab;
import splitstree6.tabs.workflow.WorkflowTab;
import splitstree6.view.alignment.AlignmentView;
import splitstree6.workflow.Workflow;
import splitstree6.workflowtree.WorkflowTreeView;
import splitstree6.xtra.latex.MenusToLaTeX;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Objects;

import static splitstree6.main.SplitsTree6.setMinWidthHeightToZero;

public class MainWindow implements IMainWindow {
	private final Parent root;
	private MainWindowPresenter presenter;
	private final MainWindowController controller;
	private final Workflow workflow = new Workflow(this);

	private final TextTabsManager textTabsManager;
	private final AlgorithmTabsManager algorithmTabsManager;

	private final ObservableList<Taxon> activeTaxa = FXCollections.observableArrayList();
	private final SelectionModel<Taxon> taxonSelectionModel = new SetSelectionModel<>();

	private final BooleanProperty dirty = new SimpleBooleanProperty(this, "dirty", false);
	private final BooleanProperty empty = new SimpleBooleanProperty(this, "empty", true);
	private final StringProperty name = new SimpleStringProperty(this, "name", "");

	private final ObjectProperty<TaxaBlock> workingTaxa = new SimpleObjectProperty<>();

	private final WorkflowTab workflowTab;
	private final DisplayTextTab methodsTab;
	private final WorkflowTreeView workflowTreeView;

	private final StringProperty fileName = new SimpleStringProperty(this, "fileName", "Untitled");
	private final BooleanProperty hasSplitsTree6File = new SimpleBooleanProperty(this, "hasSplitsTree6File", false);

	private Stage stage;

	public MainWindow() {
		Platform.setImplicitExit(false);

		{
			var fxmlLoader = new FXMLLoader();
			try (var ins = StatementFilter.applyMobileFXML(Objects.requireNonNull(MainWindowController.class.getResource("MainWindow.fxml")).openStream(), ProgramProperties.isDesktop())) {
				fxmlLoader.load(ins);
				root = fxmlLoader.getRoot();
				controller = fxmlLoader.getController();
			} catch (IOException ex) {
				throw new RuntimeException(ex);
			}

			if (false) { // print out the filtered fxml file
				try (var r = new BufferedReader(new InputStreamReader(StatementFilter.applyMobileFXML(Objects.requireNonNull(MainWindowController.class.getResource("MainWindow.fxml")).openStream(), false)))) {
					String line;
					while ((line = r.readLine()) != null) {
						System.err.println(line);
					}
				} catch (IOException ex) {
					throw new RuntimeException(ex);
				}
			}
		}
		workflow.setServiceConfigurator(s -> s.setProgressParentPane(controller.getBottomFlowPane()));

		empty.bind(Bindings.isEmpty(workflow.nodes())
				.and(Bindings.createBooleanBinding(() -> getTabByClass(InputEditorTab.class) == null, controller.getMainTabPane().getTabs())));

		final MemoryUsage memoryUsage = MemoryUsage.getInstance();
		controller.getMemoryUsageLabel().textProperty().bind(memoryUsage.memoryUsageStringProperty());

		methodsTab = new DisplayTextTab(this, "How to Cite", false);
		methodsTab.setGraphic(MaterialIcons.graphic("notes"));
		InputNoteEditor.setup(this, methodsTab.getDisplayTextView());

		workflow.validProperty().addListener(e -> updateMethodsTab());
		workflow.numberOfNodesProperty().addListener(e -> Platform.runLater(this::updateMethodsTab));

		workflowTab = new WorkflowTab(this);
		workflowTab.setGraphic(MaterialIcons.graphic("margin"));
		workflow.validProperty().addListener((v, o, n) -> {
			if (workflow.getWorkingTaxaBlock() == null) {
				activeTaxa.clear();
			} else {
				if (!Basic.equal(activeTaxa, workflow.getWorkingTaxaBlock().getTaxa()))
					activeTaxa.setAll(workflow.getWorkingTaxaBlock().getTaxa());
			}
			workingTaxa.set(workflow.getWorkingTaxaBlock());
		});

		//BasicFX.reportChanges("running",workflow.runningProperty());
		var first = new Single<>(true);
		workflow.runningProperty().addListener((v, o, n) -> {
			if (n) {
				if (first.get())
					first.set(false);
				else
					setDirty(true); // after initial run of the workflow, any further run makes document "dirty"
			}
		});

		textTabsManager = new TextTabsManager(this);
		algorithmTabsManager = new AlgorithmTabsManager(this);

		workflowTreeView = new WorkflowTreeView(this);

		fileName.addListener((v, o, n) -> name.set(n == null || n.isBlank() ? "Untitled" : FileUtils.replaceFileSuffix(FileUtils.getFileNameWithoutPath(n), "")));
		name.set("Untitled");

		presenter = new MainWindowPresenter(this);

		if (MenusToLaTeX.active) {
			Platform.runLater(() -> {
				System.out.println(MenusToLaTeX.apply(controller.getMenuBar()));
				System.exit(0);
			});
		}

		if (setMinWidthHeightToZero) {
			for (var region : BasicFX.getAllRecursively(root, Region.class)) {
				region.setMinWidth(0);
				region.setMinHeight(0);
			}
		}
	}

	@Override
	public Stage getStage() {
		return stage;
	}

	@Override
	public IMainWindow createNew() {
		return new MainWindow();
	}


	@Override
	public void show(Stage stage, double screenX, double screenY, double width, double height) {
		this.stage = stage;

		stage.getIcons().addAll(ProgramProperties.getProgramIconsFX());

		var scene = new Scene(root);

		scene.getStylesheets().add(Objects.requireNonNull(getClass().getClassLoader().getResource("jloda/fx/icons/button.css")).toExternalForm());
		scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource("MainWindow.css")).toExternalForm());
		scene.getStylesheets().add(Objects.requireNonNull(getClass().getClassLoader().getResource("jloda/resources/css/white_pane.css")).toExternalForm());

		// don't attach to scene, as we don't want this to  affect dialogs
		controller.getRootPane().getStylesheets().add(Objects.requireNonNull(getClass().getResource("clean.css")).toExternalForm());

		stage.setScene(scene);

		presenter.setStage(stage);

		getController().getMainTabPane().getTabs().add(workflowTab);

		Platform.runLater(() -> getController().getMainTabPane().getSelectionModel().select(workflowTab));

		InvalidationListener invalidationListener = e -> stage.setTitle(getName() + (isDirty() ? "*" : "") + " - " + ProgramProperties.getProgramName());
		name.addListener(invalidationListener);
		dirty.addListener(invalidationListener);
		invalidationListener.invalidated(null);
		if (ProgramProperties.isDesktop())
			stage.show();
		Platform.runLater(() -> {
			stage.setWidth(stage.getWidth() - 1);
			stage.setWidth(stage.getWidth() + 1);
		});// this hack ensures that bottom flowpane is shown

		SetupWindowMenu.apply(this, controller.getWindowMenu());
	}

	@Override
	public boolean isEmpty() {
		return empty.get();
	}

	@Override
	public void close() {
		stage.hide();
	}


	public MainWindowController getController() {
		return controller;
	}

	public MainWindowPresenter getPresenter() {
		return presenter;
	}

	public Workflow getWorkflow() {
		return workflow;
	}

	public boolean isDirty() {
		return dirty.get();
	}

	public BooleanProperty dirtyProperty() {
		return dirty;
	}

	public void setDirty(boolean dirty) {
		this.dirty.set(dirty);
	}

	/**
	 * marks this window as modified whenever a change is recorded with the given undo manager, or is undone or
	 * redone. Emptying the undo manager does not mark the window: that is done after a document has been read, to
	 * drop what restoring the saved options has put there
	 *
	 * @param undoManager the undo manager of a view of this window
	 */
	public void setDirtyOnEdit(UndoManager undoManager) {
		// a change is recorded or redone: the undo stack grows
		undoManager.undoStackSizeProperty().addListener((v, o, n) -> {
			if (n.intValue() > o.intValue())
				setDirty(true);
		});
		// a change is undone: the redo stack changes and is not empty. The value is read here because a property
		// reports that it has changed only once, until someone reads it
		undoManager.redoableProperty().addListener(e -> {
			if (undoManager.isRedoable())
				setDirty(true);
		});
	}

	public String getName() {
		return name.get();
	}

	public ReadOnlyStringProperty nameProperty() {
		return name;
	}

	public Tab getTabByClass(Class clazz) {
		for (var tab : controller.getMainTabPane().getTabs()) {
			if (tab.getClass() == clazz)
				return tab;
		}
		return null;
	}

	public IDisplayTab getByName(String name) {
		for (var tab : controller.getMainTabPane().getTabs()) {
			if (tab instanceof IDisplayTab displayTab)
				return displayTab;
		}
		for (var tab : controller.getAlgorithmTabPane().getTabs()) {
			if (tab instanceof IDisplayTab displayTab)
				return displayTab;
		}
		return null;
	}

	public SelectionModel<Taxon> getTaxonSelectionModel() {
		return taxonSelectionModel;
	}

	public ReadOnlyBooleanProperty emptyProperty() {
		return empty;
	}

	@Override
	public Pane getNotificationPane() {
		// the document area, not the whole window: the root pane's bottom 30 pixels are the status
		// bar, and a notification stacked at the bottom of the window would sit on top of it
		return controller.getCenterAnchorPane();
	}

	public Parent getRoot() {
		return root;
	}

	public void addTabToMainTabPane(Tab tab) {
		try {
			if (tab != null && !controller.getMainTabPane().getTabs().contains(tab))
				controller.getMainTabPane().getTabs().add(tab);
		} catch (Exception ex) {
			Basic.caught(ex);
		}
	}

	public void removeTabFromMainTabPane(Tab tab) {
		controller.getMainTabPane().getTabs().remove(tab);
	}

	public TextTabsManager getTextTabsManager() {
		return textTabsManager;
	}

	public AlgorithmTabsManager getAlgorithmTabsManager() {
		return algorithmTabsManager;
	}

	public WorkflowTreeView getWorkflowTreeView() {
		return workflowTreeView;
	}

	public String getFileName() {
		return fileName.get();
	}

	public StringProperty fileNameProperty() {
		return fileName;
	}

	public void setFileName(String fileName) {
		this.fileName.set(fileName);
	}

	public boolean isHasSplitsTree6File() {
		return hasSplitsTree6File.get();
	}

	public BooleanProperty hasSplitsTree6FileProperty() {
		return hasSplitsTree6File;
	}

	public void setHasSplitsTree6File(boolean hasSplitsTree6File) {
		this.hasSplitsTree6File.set(hasSplitsTree6File);
	}

	public ObservableList<Taxon> getActiveTaxa() {
		return activeTaxa;
	}

	public TaxaBlock getWorkingTaxa() {
		return workingTaxa.get();
	}

	public ReadOnlyObjectProperty<TaxaBlock> workingTaxaProperty() {
		return workingTaxa;
	}

	public void updateMethodsTab() {
		methodsTab.replaceText(workflow.isValid() ? ExtractMethodsText.getInstance().apply(workflow) : "");
	}

	public WorkflowTab getWorkflowTab() {
		return workflowTab;
	}

	public AlignmentView getAlignmentViewer() {
		var alignmentViewNode = getWorkflow().getAlignmentViewNode();
		if (alignmentViewNode != null && alignmentViewNode.getDataBlock() instanceof ViewBlock viewBlock) {
			return (AlignmentView) viewBlock.getView();
		} else
			return null;
	}

	public void setPresenter(MainWindowPresenter presenter) {
		this.presenter = presenter;
	}
}
