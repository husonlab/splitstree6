/*
 *  TreePagesViewPresenter.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.view.trees.treepages;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.ObservableSet;
import javafx.geometry.Bounds;
import javafx.geometry.Dimension2D;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.MenuItem;
import javafx.scene.layout.Pane;
import javafx.util.StringConverter;
import jloda.fx.control.RichTextLabel;
import jloda.fx.find.FindToolBar;
import jloda.fx.util.BasicFX;
import jloda.fx.util.ClipboardUtils;
import jloda.fx.util.SwipeUtils;
import jloda.phylo.PhyloTree;
import jloda.phylogeny.layout.Averaging;
import jloda.util.NumberUtils;
import jloda.util.StringUtils;
import splitstree6.layout.tree.LayoutOrientation;
import splitstree6.layout.tree.PaneLabel;
import splitstree6.layout.tree.TreeDiagramType;
import splitstree6.tabs.IDisplayTabPresenter;
import splitstree6.utils.TreesUtils;
import splitstree6.view.findreplace.FindReplaceTaxa;
import splitstree6.view.utils.ExportUtils;
import splitstree6.window.MainWindow;

import java.util.ArrayList;

/**
 * multi tree view presenter
 * Daniel Huson, 11.2021
 */
public class TreePagesViewPresenter implements IDisplayTabPresenter {
	private final MainWindow mainWindow;
	private final TreePagesView view;

	private final TreePagesViewController controller;

	private final ObjectProperty<RowsCols> rowsAndCols = new SimpleObjectProperty<>(this, "rowsAndCols", new RowsCols(0, 0));

	private final ObjectProperty<Dimension2D> boxDimensions = new SimpleObjectProperty<>(this, "boxDimensions", new Dimension2D(0, 0));

	private final ObjectProperty<TreePageFactory> treePageFactory = new SimpleObjectProperty<>(this, "treePageFactory", null);

	private final BooleanProperty changingOrientation = new SimpleBooleanProperty(this, "changingOrientation", false);

	private final FindToolBar findToolBar;

	/**
	 * constructor
	 */
	public TreePagesViewPresenter(MainWindow mainWindow, TreePagesView view, ObjectProperty<Bounds> targetBounds, ObservableList<PhyloTree> phyloTrees) {
		this.mainWindow = mainWindow;
		this.view = view;

		controller = view.getController();

		final ObservableSet<TreeDiagramType> disabledDiagrams = FXCollections.observableSet();
		view.reticulatedProperty().addListener((v, o, n) -> {
			disabledDiagrams.clear();
			if (n) {
				disabledDiagrams.add(TreeDiagramType.TriangularCladogram);
			}
			if (view.getOptionDiagram() == TreeDiagramType.TriangularCladogram)
				view.setOptionDiagram(TreeDiagramType.RectangularCladogram);
		});

		{
			var menuButton = controller.getDiagramMenuButton();
			menuButton.setPrefWidth(50);
			menuButton.setMinWidth(Pane.USE_PREF_SIZE);
			menuButton.setMaxWidth(Pane.USE_PREF_SIZE);

			menuButton.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
			for (var diagram : TreeDiagramType.values()) {
				var menuItem = new MenuItem(diagram.name());
				menuItem.setGraphic(diagram.icon());
				menuItem.setOnAction(e -> view.setOptionDiagram(diagram));
				menuButton.getItems().add(menuItem);
			}
			view.optionDiagramProperty().addListener((v, o, n) -> {
				if (n != null)
					menuButton.setGraphic(n.icon());
			});
			if (view.getOptionDiagram() != null)
				menuButton.setGraphic(view.getOptionDiagram().icon());
		}

		controller.getRotateLeftButton().setOnAction(e -> view.setOptionOrientation(LayoutOrientation.valueOf(view.getOptionOrientation()).getRotateLeft(90).toString()));
		// not while a change of orientation is under way: the trees ignore a change until they have finished the last one
		controller.getRotateLeftButton().disableProperty().bind(view.emptyProperty().or(changingOrientation));
		controller.getRotateRightButton().setOnAction(e -> view.setOptionOrientation(LayoutOrientation.valueOf(view.getOptionOrientation()).getRotateRight(90).toString()));
		controller.getRotateRightButton().disableProperty().bind(controller.getRotateLeftButton().disableProperty());
		controller.getFlipHorizontalButton().setOnAction(e -> view.setOptionOrientation(LayoutOrientation.valueOf(view.getOptionOrientation()).getFlipHorizontal().toString()));
		controller.getFlipHorizontalButton().disableProperty().bind(controller.getRotateLeftButton().disableProperty());

		controller.getFlipVerticalButton().setOnAction(e -> view.setOptionOrientation(LayoutOrientation.valueOf(view.getOptionOrientation()).getFlipVertical().toString()));
		controller.getFlipVerticalButton().disableProperty().bind(controller.getRotateLeftButton().disableProperty());


		final ObservableSet<Averaging> disabledAveraging = FXCollections.observableSet();
		view.optionDiagramProperty().addListener((v, o, n) -> {
			disabledAveraging.clear();
			if (n == TreeDiagramType.RadialPhylogram) {
				disabledAveraging.add(Averaging.ChildAverage);
			}
		});

		controller.getAveragingCBox().getItems().addAll(Averaging.values());
		controller.getAveragingCBox().valueProperty().bindBidirectional(view.optionAveragingProperty());
		controller.getAveragingCBox().setConverter(new StringConverter<>() {
			@Override
			public String toString(Averaging value) {
				return value == null ? "" : Averaging.createLabel(value);
			}

			@Override
			public Averaging fromString(String string) {
				return null; // not used for non-editable choice box
			}
		});


		view.optionRowsProperty().addListener((v, o, n) -> {
			if (rowsAndCols.get().rows() != n.intValue())
				rowsAndCols.set(new RowsCols(n.intValue(), rowsAndCols.get().cols()));
		});

		view.optionColsProperty().addListener((v, o, n) -> {
			if (rowsAndCols.get().cols() != n.intValue())
				rowsAndCols.set(new RowsCols(rowsAndCols.get().rows(), n.intValue()));
		});

		var changing = new SimpleBooleanProperty(false);

		rowsAndCols.addListener((v, o, n) -> {
			if (n != null) {
				view.setOptionRows(n.rows());
				view.setOptionCols(n.cols());
				view.setOptionZoomFactor(1);
				view.setOptionFontScaleFactor(1);
				if (!changing.get()) {
					changing.set(true);
					try {
						controller.getRowsColsTextField().setText(n.toString());
					} finally {
						changing.set(false);
					}

				}
			}
		});

		controller.getRowsColsTextField().setOnAction(e -> {
			var rowsCols = RowsCols.valueOf(controller.getRowsColsTextField().getText());
			if (rowsCols != null) {
				if (!changing.get()) {
					changing.set(true);
					try {
						rowsAndCols.set(rowsCols);
					} finally {
						changing.set(false);
					}
				}
			}
		});

		rowsAndCols.set(new RowsCols(view.getOptionRows(), view.getOptionCols()));

		controller.getTreeCBox().valueProperty().addListener((v, o, n) -> {
			if (n != null) {
				var index = phyloTrees.indexOf(n);
				var page = index / (view.getOptionRows() * view.getOptionCols()) + 1;
				view.setPageNumber(page);
			}
		});
		controller.getTreeCBox().setItems(phyloTrees);

		InvalidationListener updateTreeInvalidationListener = e -> {
			var t = (view.getPageNumber() - 1) * (view.getOptionRows() * view.getOptionCols());
			if (t >= 0 && t < phyloTrees.size())
				controller.getTreeCBox().setValue(phyloTrees.get(t));
			else
				controller.getTreeCBox().setValue(null);
		};

		view.pageNumberProperty().addListener(updateTreeInvalidationListener);
		view.optionRowsProperty().addListener(updateTreeInvalidationListener);
		view.optionColsProperty().addListener(updateTreeInvalidationListener);
		view.getTrees().addListener(updateTreeInvalidationListener);

		targetBounds.addListener((v, o, n) -> {
			var width = n.getWidth();
			var height = Math.max(150, n.getHeight() - 150);
			controller.getPagination().setPrefWidth(width);
			controller.getPagination().setPrefHeight(height);
			boxDimensions.set(new Dimension2D(width / view.getOptionCols() - 5, height / view.getOptionRows() - 5));
			if (false)
				Platform.runLater(() -> mainWindow.getController().getLayoutLabelsMenuItem().getOnAction().handle(null));
		});

		rowsAndCols.addListener((v, o, n) -> boxDimensions.set(new Dimension2D(boxDimensions.get().getWidth() * o.cols() / n.cols(), boxDimensions.get().getHeight() * o.rows() / n.rows())));

		var numberOfPages = new SimpleIntegerProperty(0);

		view.pageNumberProperty().addListener((v, o, n) -> controller.getPagination().setCurrentPageIndex(n.intValue() - 1));
		controller.getPagination().currentPageIndexProperty().addListener((v, o, n) -> view.setPageNumber(n.intValue() + 1));

		treePageFactory.set(new TreePageFactory(mainWindow, view, phyloTrees, view.optionRowsProperty(), view.optionColsProperty(), boxDimensions));
		changingOrientation.bind(treePageFactory.get().changingOrientationBinding());
		changingOrientation.addListener((v, o, n) -> {
			if (n)
				disableUndoRedoWhileChangingOrientation();
		});

		controller.getPagination().pageFactoryProperty().bind(treePageFactory);
		controller.getPagination().pageCountProperty().bind(numberOfPages);

		{
			InvalidationListener invalidationListener = e -> numberOfPages.set(1 + (phyloTrees.size() - 1) / (rowsAndCols.get().rows() * rowsAndCols.get().cols()));
			rowsAndCols.addListener(invalidationListener);
			phyloTrees.addListener(invalidationListener);
			invalidationListener.invalidated(null);
		}

		view.pageNumberProperty().addListener((v, o, n) -> {
			if (n.intValue() < 1)
				Platform.runLater(() -> view.setPageNumber(1));
			else if (n.intValue() >= numberOfPages.get())
				Platform.runLater(() -> view.setPageNumber((Math.max(1, numberOfPages.get()))));
		});

		{
			var labelProperty = new SimpleStringProperty();
			BasicFX.makeMultiStateToggle(controller.getShowTreeNamesToggleButton(), view.getOptionTreeLabels().label(), labelProperty, "-", "n", "d");
			labelProperty.addListener((v, o, n) -> view.setOptionTreeLabels(PaneLabel.valueOfLabel(n)));
		}

		findToolBar = FindReplaceTaxa.create(mainWindow, view.getUndoManager());
		findToolBar.setShowFindToolBar(false);
		controller.getvBox().getChildren().add(findToolBar);

		// FindReplaceUtils.setup(findToolBar, controller.getFindToggleButton(), true);

		controller.getZoomInButton().setOnAction(e -> this.view.setOptionZoomFactor(1.1 * this.view.getOptionZoomFactor()));
		controller.getZoomInButton().disableProperty().bind(this.view.emptyProperty().or(this.view.optionZoomFactorProperty().greaterThan(4.0 / 1.1)));
		controller.getZoomOutButton().setOnAction(e -> this.view.setOptionZoomFactor((1.0 / 1.1) * this.view.getOptionZoomFactor()));
		controller.getZoomOutButton().disableProperty().bind(this.view.emptyProperty());

		var undoManager = view.getUndoManager();
		rowsAndCols.addListener((v, o, n) -> undoManager.add("grid dimensions", rowsAndCols, o, n));
		// turning a page is not recorded for undo: like zooming, it changes how the document is looked at, not the document
		view.optionDiagramProperty().addListener((v, o, n) -> undoManager.add("diagram type", view.optionDiagramProperty(), o, n));
		view.optionOrientationProperty().addListener((v, o, n) -> undoManager.add("layout orientation", view.optionOrientationProperty(), o, n));
		view.optionTreeLabelsProperty().addListener((v, o, n) -> undoManager.add("show tree names", view.optionTreeLabelsProperty(), o, n));
		view.optionJustifyLabelsProperty().addListener((v, o, n) -> undoManager.add("justify labels", view.optionJustifyLabelsProperty(), o, n));
		controller.getJustifyLabelsToggleButton().selectedProperty().bindBidirectional(view.optionJustifyLabelsProperty());
		view.optionFontScaleFactorProperty().addListener((v, o, n) -> undoManager.add("font size", view.optionFontScaleFactorProperty(), o, n));
		// zooming is not recorded for undo: it changes how the document is looked at, not the document

		view.viewTabProperty().addListener((v, o, n) -> {
			if (n != null) {
				Platform.runLater(() -> controller.getvBox().getChildren().add(0, n.getAlgorithmBreadCrumbsToolBar()));
			}
		});
		view.emptyProperty().addListener(e -> view.getRoot().setDisable(view.emptyProperty().get()));

		SwipeUtils.setConsumeSwipes(controller.getAnchorPane());

		Platform.runLater(this::setupMenuItems);
	}

	/**
	 * no undo or redo while a change of orientation is under way: the trees ignore a change until they have finished the last one.
	 * The main window binds undo and redo to the undo manager alone, before it calls setupMenuItems
	 */
	private void disableUndoRedoWhileChangingOrientation() {
		if (mainWindow.getPresenter() != null && mainWindow.getPresenter().getSelectedDisplayTab() == view.getViewTab()) {
			var mainController = mainWindow.getController();
			mainController.getUndoButton().disableProperty().bind(view.getUndoManager().undoableProperty().not().or(changingOrientation));
			mainController.getRedoButton().disableProperty().bind(view.getUndoManager().redoableProperty().not().or(changingOrientation));
		}
	}

	@Override
	public void setupMenuItems() {
		var mainController = mainWindow.getController();

		mainController.getCutMenuItem().disableProperty().bind(new SimpleBooleanProperty(true));
		mainController.getPasteMenuItem().disableProperty().bind(new SimpleBooleanProperty(true));

		mainController.getCopyMenuItem().setOnAction(e -> {
			var list = new ArrayList<String>();
			for (var taxon : mainWindow.getTaxonSelectionModel().getSelectedItems()) {
				list.add(RichTextLabel.getRawText(taxon.getDisplayLabelOrName()).trim());
			}
			if (!list.isEmpty()) {
				ClipboardUtils.putString(StringUtils.toString(list, "\n"));
			} else {
				mainWindow.getController().getCopyNewickMenuItem().fire();
			}
		});
		mainController.getCopyMenuItem().disableProperty().bind(view.emptyProperty());

		mainController.getCopyNewickMenuItem().setOnAction(e -> {
			var page = view.getPageNumber();
			var count = view.getOptionCols() * view.getOptionRows();
			var bot = (page - 1) * count;
			var top = Math.min(view.getTrees().size(), page * count);
			var buf = new StringBuilder();
			for (var t = bot; t < top; t++) {
				buf.append(TreesUtils.toBracketStringWithComments(view.getTrees().get(t), true)).append(";\n");
			}
			ClipboardUtils.putString(buf.toString());
		});
		mainController.getCopyNewickMenuItem().disableProperty().bind(view.emptyProperty());

		mainWindow.getController().getIncreaseFontSizeMenuItem().setOnAction(e -> view.setOptionFontScaleFactor(1.2 * view.getOptionFontScaleFactor()));
		mainWindow.getController().getIncreaseFontSizeMenuItem().disableProperty().bind(view.emptyProperty());
		mainWindow.getController().getDecreaseFontSizeMenuItem().setOnAction(e -> view.setOptionFontScaleFactor((1.0 / 1.2) * view.getOptionFontScaleFactor()));
		mainWindow.getController().getDecreaseFontSizeMenuItem().disableProperty().bind(view.emptyProperty());

		mainController.getZoomInMenuItem().setOnAction(controller.getZoomInButton().getOnAction());
		mainController.getZoomInMenuItem().disableProperty().bind(controller.getZoomInButton().disableProperty());
		mainController.getZoomOutMenuItem().setOnAction(controller.getZoomOutButton().getOnAction());
		mainController.getZoomOutMenuItem().disableProperty().bind(controller.getZoomOutButton().disableProperty());

		mainController.getLayoutLabelsMenuItem().setOnAction(e -> treePageFactory.get().updateLabelLayout(LayoutOrientation.valueOf(view.getOptionOrientation())));
		mainController.getLayoutLabelsMenuItem().disableProperty().bind(view.emptyProperty().or(view.optionDiagramProperty().isNotEqualTo(TreeDiagramType.RadialPhylogram)));

		disableUndoRedoWhileChangingOrientation();

		mainController.getRotateLeftMenuItem().setOnAction(controller.getRotateLeftButton().getOnAction());
		mainController.getRotateLeftMenuItem().disableProperty().bind(controller.getRotateLeftButton().disableProperty());
		mainController.getRotateRightMenuItem().setOnAction(controller.getRotateRightButton().getOnAction());
		mainController.getRotateRightMenuItem().disableProperty().bind(controller.getRotateRightButton().disableProperty());
		mainController.getFlipMenuItem().setOnAction(controller.getFlipHorizontalButton().getOnAction());
		mainController.getFlipMenuItem().disableProperty().bind(controller.getFlipHorizontalButton().disableProperty());

		mainController.getShowQRCodeMenuItem().setSelected(false);
		mainController.getShowQRCodeMenuItem().disableProperty().unbind();
		mainController.getShowQRCodeMenuItem().setDisable(true);

		ExportUtils.setup(mainWindow, view.getViewTab().getDataNode(), view.emptyProperty());
	}

	private record RowsCols(int rows, int cols) {
		public static RowsCols valueOf(String str) {
			if (str != null) {
				var tokens = StringUtils.split(str, 'x');
				if (tokens.length == 2 && NumberUtils.isInteger(tokens[0]) && NumberUtils.isInteger(tokens[1]))
					return new RowsCols(NumberUtils.parseInt(tokens[0]), NumberUtils.parseInt(tokens[1]));
			}
			return null;
		}

		public String toString() {
			return rows + " x " + cols;
		}
	}

	public FindToolBar getFindToolBar() {
		return findToolBar;
	}

	@Override
	public boolean allowFindReplace() {
		return true;
	}
}
