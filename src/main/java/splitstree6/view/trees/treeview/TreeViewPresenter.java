/*
 *  TreeViewPresenter.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.view.trees.treeview;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.collections.SetChangeListener;
import javafx.collections.WeakSetChangeListener;
import javafx.geometry.Bounds;
import javafx.geometry.Dimension2D;
import javafx.geometry.Insets;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.util.StringConverter;
import jloda.fx.control.RichTextLabel;
import jloda.fx.find.FindToolBar;
import jloda.fx.qr.QRViewUtils;
import jloda.fx.qr.TreeNewickQR;
import jloda.fx.util.BasicFX;
import jloda.fx.util.ClipboardUtils;
import jloda.fx.util.RunAfterAWhile;
import jloda.fx.util.SwipeUtils;
import jloda.graph.Graph;
import jloda.phylo.PhyloTree;
import jloda.phylogeny.layout.Averaging;
import jloda.phylogeny.layout.LayoutRootedPhylogeny;
import jloda.util.Basic;
import jloda.util.Single;
import jloda.util.StringUtils;
import splitstree6.data.parts.Taxon;
import splitstree6.layout.Zoom;
import splitstree6.layout.tree.LayoutOrientation;
import splitstree6.layout.tree.PaneLabel;
import splitstree6.layout.tree.TreeDiagramType;
import splitstree6.tabs.IDisplayTabPresenter;
import splitstree6.utils.TreesUtils;
import splitstree6.view.findreplace.FindReplaceTaxa;
import splitstree6.view.format.edgelabel.LabelEdgesBy;
import splitstree6.view.utils.ExportUtils;
import splitstree6.window.MainWindow;

import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.Arrays;

/**
 * single tree presenter
 * Daniel Huson 3.2022
 */
public class TreeViewPresenter implements IDisplayTabPresenter {
	private final LongProperty updateCounter = new SimpleLongProperty(0L);

	private final MainWindow mainWindow;
	private final TreeView view;
	private final TreeViewController controller;

	private final FindToolBar findToolBar;

	private final ObjectProperty<TreePane> treePane = new SimpleObjectProperty<>(this, "treePane");
	private final ObjectProperty<PhyloTree> tree;

	private final BooleanProperty changingOrientation = new SimpleBooleanProperty(this, "changingOrientation", false);

	private final Consumer<Boolean> update;


	private final BooleanProperty showScaleBar = new SimpleBooleanProperty(true);

	private final SetChangeListener<Taxon> selectionChangeListener;

	/**
	 * the tree view presenter
	 *
	 * @param mainWindow
	 * @param view
	 * @param targetBounds
	 */
	public TreeViewPresenter(MainWindow mainWindow, TreeView view, ObjectProperty<Bounds> targetBounds) {
		this.mainWindow = mainWindow;
		this.view = view;
		this.controller = view.getController();
		this.tree = view.treeProperty();

		view.optionTreeProperty().addListener((v, o, n) -> {
			var nTree = n.intValue();
			if (nTree > 0 && nTree <= view.getTrees().size())
				tree.set(view.getTrees().get(nTree - 1));
			else
				tree.set(null);
			if (tree.get() != null && tree.get().hasReticulateEdges() && view.getOptionDiagram() == TreeDiagramType.TriangularCladogram)
				Platform.runLater(() -> view.setOptionDiagram(TreeDiagramType.RectangularCladogram));
		});

		view.getTrees().addListener((InvalidationListener) e -> {
			controller.getTreeCBox().getItems().setAll(view.getTrees().stream().map(Graph::getName).collect(Collectors.toList()));
			if (view.getOptionTree() == 0 && !view.getTrees().isEmpty())
				view.setOptionTree(1);
			if (view.getOptionTree() >= 1 && view.getOptionTree() <= view.getTrees().size()) {
				controller.getTreeCBox().setValue(controller.getTreeCBox().getItems().get(view.getOptionTree() - 1));
				tree.set(view.getTrees().get(view.getOptionTree() - 1));
			}

			Platform.runLater(() -> {
				try {
					if (view.getOptionLabelEdgesBy() == LabelEdgesBy.None) {
						var dirty = mainWindow.isDirty();
						if (tree.get().hasEdgeConfidences())
							view.setOptionLabelEdgesBy(LabelEdgesBy.Confidence);
						else if (tree.get().hasEdgeProbabilities())
							view.setOptionLabelEdgesBy(LabelEdgesBy.Probability);
						mainWindow.setDirty(dirty);
					}
				} catch (Exception ex) {
					Basic.caught(ex);
				}
			});
		});

		view.optionTreeProperty().addListener((v, o, n) -> {
			var index = n.intValue() - 1;
			if (index >= 0 && index < controller.getTreeCBox().getItems().size())
				controller.getTreeCBox().setValue(controller.getTreeCBox().getItems().get(index));
		});

		controller.getTreeCBox().valueProperty().addListener((v, o, n) -> {
			if (n != null) {
				var i = controller.getTreeCBox().getItems().indexOf(n);
				if (i >= 0 && i < view.size()) {
					view.setOptionTree(i + 1);
					return;
				}
			}
			view.setOptionTree(0);
		});

		controller.getNextButton().setOnAction(e -> view.setOptionTree(view.getOptionTree() + 1));
		controller.getNextButton().disableProperty().bind(Bindings.size(view.getTrees()).isEqualTo(0).or(view.optionTreeProperty().greaterThanOrEqualTo(Bindings.size(view.getTrees()))));

		controller.getPreviousButton().setOnAction(e -> view.setOptionTree(view.getOptionTree() - 1));
		controller.getPreviousButton().disableProperty().bind(Bindings.size(view.getTrees()).isEqualTo(0).or(view.optionTreeProperty().lessThanOrEqualTo(1)));

		{
			var labelProperty = new SimpleStringProperty();
			BasicFX.makeMultiStateToggle(controller.getShowTreeNamesToggleButton(), view.getOptionPaneLabel().label(), labelProperty, "-", "n", "d", "s", "N", "D");
			labelProperty.addListener((v, o, n) -> {
				var value = PaneLabel.valueOfLabel(n);
				showScaleBar.set(value.showScaleBar());
				view.setOptionPaneLabel(value);
			});
			showScaleBar.set(view.getOptionPaneLabel().showScaleBar());
		}
		view.optionPaneLabelProperty().addListener((v, o, n) -> {
			PaneLabel.setLabel(tree.get(), n, controller.getTreeNameLabel());
		});
		tree.addListener((v, o, n) -> PaneLabel.setLabel(n, view.getOptionPaneLabel(), controller.getTreeNameLabel()));
		PaneLabel.setLabel(tree.get(), view.getOptionPaneLabel(), controller.getTreeNameLabel());

		var toScale = new SimpleBooleanProperty(this, "toScale", view.getOptionDiagram().isPhylogram());
		var lockAspectRatio = new SimpleBooleanProperty(this, "lockAspectRatio");

		view.optionDiagramProperty().addListener((v, o, n) -> {
			toScale.set(n.isPhylogram());
			lockAspectRatio.set(n.isRadialOrCircular());
		});
		lockAspectRatio.set(view.getOptionDiagram() != null && view.getOptionDiagram().isRadialOrCircular());
		toScale.set(view.getOptionDiagram() != null && view.getOptionDiagram().isPhylogram());

		var scrollPane = controller.getScrollPane();

		scrollPane.lockAspectRatioProperty().bind(lockAspectRatio);
		scrollPane.setRequireShiftOrControlToZoom(false);
		scrollPane.setPannable(true);
		scrollPane.setPadding(new Insets(10, 0, 0, 10));

		final ObservableSet<TreeDiagramType> disabledDiagrams = FXCollections.observableSet();
		view.reticulatedProperty().addListener((v, o, n) -> {
			disabledDiagrams.clear();
			if (n) {
				disabledDiagrams.add(TreeDiagramType.TriangularCladogram);
			}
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

		controller.getScaleBar().visibleProperty().bind(toScale.and(showScaleBar));

		{
			final InvalidationListener scaleListener = e -> {
				if (treePane.get() == null) {
					controller.getScaleBar().factorXProperty().unbind();
					changingOrientation.unbind();
				} else {
					controller.getScaleBar().factorXProperty().bind(LayoutOrientation.valueOf(view.getOptionOrientation()).isWidthHeightSwitched() ? treePane.get().scaleYProperty() : treePane.get().scaleXProperty());
					changingOrientation.bind(treePane.get().changingOrientationProperty());
				}
			};
			treePane.addListener(scaleListener);
			view.optionOrientationProperty().addListener(scaleListener);
			scaleListener.invalidated(null);
		}
		changingOrientation.addListener((v, o, n) -> {
			if (n)
				disableUndoRedoWhileChangingOrientation();
		});

		tree.addListener((v, o, n) -> {
			if (o != null) // not the first tree
				TreeViewEdits.clearEdits(view.optionEditsProperty());
		});

		final Single<Double> hZoomOld = new Single<>(1.0);
		final Single<Double> vZoomOld = new Single<>(1.0);

		update = optimize -> {
			if (tree.get() != null) {
				scrollPane.setContent(new Pane());
				view.setOptionOrientation(LayoutOrientation.Rotate0DegString);

				scrollPane.resetZoom();
				hZoomOld.set(scrollPane.getZoomFactorX());
				vZoomOld.set(scrollPane.getZoomFactorY());

				if (tree.get().hasReticulateEdges() && view.getOptionDiagram() == TreeDiagramType.TriangularCladogram) {
					view.setOptionDiagram(TreeDiagramType.RectangularCladogram);
				}

				// Key the debounce by this presenter instance, NOT by the tree's name. RunAfterAWhile keeps a single
				// static key->job map, so using the tree name as key made independent TreeView panes that happen to
				// show equally-named trees (e.g. several PhyloFusion networks all called "N1") overwrite each other's
				// pending layout job - only the last survived and the other panes came up blank. The other tree views
				// (Tanglegram, TreePages, DensiTree) all key by a per-instance object, which is why only TreeView was
				// affected. A per-instance key still coalesces this pane's own rapid updates, which is all we want.
				RunAfterAWhile.apply(this, () -> Platform.runLater(() -> {
					var tree = this.tree.get();
					var bounds = targetBounds.get();
					if (bounds != null) {
						var width = bounds.getWidth();
						var height = bounds.getHeight();
						if (lockAspectRatio.get())
							width = height = Math.min(width, height);
						var box = new Dimension2D(view.getOptionHorizontalZoomFactor() * width - 100, view.getOptionVerticalZoomFactor() * height - 150);

						if (!view.emptyProperty().get()) {
							var pane = new TreePane(mainWindow, controller.getScrollPane(), view.getUndoManager(), mainWindow.getWorkflow().getWorkingTaxaBlock(), tree, mainWindow.getTaxonSelectionModel(), box.getWidth(), box.getHeight(),
									view.getOptionDiagram(), view.getOptionLabelEdgesBy(), view.getOptionAveraging(), LayoutRootedPhylogeny.Scaling.LateBranching, view.optionOrientationProperty(), view.optionFontScaleFactorProperty(),
									null, controller.getScaleBar().unitLengthXProperty(), view.getNodeShapeMap(), view.getEdgeShapeMap(), optimize, true, view.isOptionJustifyLabels());
							view.setEdgeSelectionModel(pane.getEdgeSelectionModel());
							treePane.set(pane);
							pane.setRunAfterUpdate(() -> {
								if (view.getOptionEdits().length > 0) {
									// edits from an older file name their edges by id; they come back named by position
									var edits = TreeEdits.applyEdits(view.getOptionEdits(), view.getEdgeShapeMap());
									if (!Arrays.equals(edits, view.getOptionEdits()))
										view.setOptionEdits(edits);
								}
								updateCounter.set(updateCounter.get() + 1);
							});
							pane.drawTree();

							scrollPane.setContent(pane);
						} else {
							treePane.set(null);
							updateCounter.set(updateCounter.get() + 1);
							scrollPane.setContent(new Pane());
						}
					}
				}));
			} else {
				// no current tree (e.g. an upstream filter matched nothing): clear the drawing so the pane shows
				// nothing. The info line is handled by updateBreadCrumbs in TreeView, which shows "n: <ntax>".
				treePane.set(null);
				scrollPane.setContent(new Pane());
			}
		};

		scrollPane.setUpdateScaleMethod(() -> {
			Platform.runLater(() -> {
				view.setOptionHorizontalZoomFactor(scrollPane.getZoomFactorX() * view.getOptionHorizontalZoomFactor());
				view.setOptionVerticalZoomFactor(scrollPane.getZoomFactorY() * view.getOptionVerticalZoomFactor());
			});
		});

		InvalidationListener zoomChangedListener = e -> {
			var hZoomFactor = view.getOptionHorizontalZoomFactor();
			var vZoomFactor = view.getOptionVerticalZoomFactor();


			if (scrollPane.isLockAspectRatio()) {
				hZoomFactor = vZoomFactor;
			}

			if (hZoomOld.get() != hZoomFactor || vZoomOld.get() != vZoomFactor) {
				Zoom.apply(hZoomFactor / hZoomOld.get(), vZoomFactor / vZoomOld.get(), view.getNodeShapeMap(), view.getEdgeShapeMap());
				hZoomOld.set(hZoomFactor);
				vZoomOld.set(vZoomFactor);
			}
		};


		view.optionHorizontalZoomFactorProperty().addListener(zoomChangedListener);
		view.optionVerticalZoomFactorProperty().addListener(zoomChangedListener);


		if (false)
			view.optionFontScaleFactorProperty().addListener(e -> {
				//if (treePane.get() != null)
				//	ProgramExecutorService.submit(100, () -> Platform.runLater(() -> treePane.get().layoutLabels(treeView.getOptionOrientation())));
			});

		view.getTrees().addListener((InvalidationListener) e -> update.accept(true));
		view.optionTreeProperty().addListener(e -> update.accept(true));
		view.optionDiagramProperty().addListener(e -> update.accept(false));
		view.optionLabelEdgesByProperty().addListener(e -> update.accept(false));
		view.optionJustifyLabelsProperty().addListener(e -> update.accept(false));
		controller.getJustifyLabelsToggleButton().selectedProperty().bindBidirectional(view.optionJustifyLabelsProperty());
		controller.getJustifyLabelsToggleButton().disableProperty().bind(view.emptyProperty());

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

		view.optionAveragingProperty().addListener(e -> update.accept(false));

		controller.getContractHorizontallyButton().setOnAction(e -> {
			view.setOptionHorizontalZoomFactor(view.getOptionHorizontalZoomFactor() / 1.1);
		});
		controller.getContractHorizontallyButton().disableProperty().bind(view.emptyProperty().or(lockAspectRatio));

		controller.getExpandHorizontallyButton().setOnAction(e -> {
			view.setOptionHorizontalZoomFactor(view.getOptionHorizontalZoomFactor() * 1.1);
		});
		controller.getExpandHorizontallyButton().disableProperty().bind(view.emptyProperty().or(lockAspectRatio).or(view.optionHorizontalZoomFactorProperty().greaterThan(10000.0)));

		controller.getContractVerticallyButton().setOnAction(e -> {
			view.setOptionVerticalZoomFactor((1.0 / 1.1) * view.getOptionVerticalZoomFactor());
			if (lockAspectRatio.get())
				view.setOptionHorizontalZoomFactor((1.0 / 1.1) * view.getOptionHorizontalZoomFactor());
		});
		controller.getContractVerticallyButton().disableProperty().bind(view.emptyProperty());

		controller.getExpandVerticallyButton().setOnAction(e -> {
			view.setOptionVerticalZoomFactor(1.1 * view.getOptionVerticalZoomFactor());
			if (lockAspectRatio.get())
				view.setOptionHorizontalZoomFactor(1.1 * view.getOptionHorizontalZoomFactor());
		});
		controller.getExpandVerticallyButton().disableProperty().bind(view.emptyProperty().or(view.optionVerticalZoomFactorProperty().greaterThan(10000)));

		controller.getExpandCollapseVerticallyButton().setOnAction(e -> {
			var minLabelHeight = treePane.get().getMinLabelHeight();
			if (minLabelHeight.isPresent()) {
				if (minLabelHeight.getAsDouble() < 10) {
					var factor = 14.0 / minLabelHeight.getAsDouble();
					view.setOptionVerticalZoomFactor(factor * view.getOptionVerticalZoomFactor());
					if (lockAspectRatio.get()) {
						view.setOptionHorizontalZoomFactor(factor * view.getOptionHorizontalZoomFactor());
					}
				} else {
					// fit to pane:
					var total = (controller.getScrollPane().getVerticalScrollBar().getMax() - controller.getScrollPane().getVerticalScrollBar().getMin());
					var extent = controller.getScrollPane().getVerticalScrollBar().getVisibleAmount();
					var factor = extent / total;
					view.setOptionVerticalZoomFactor(factor * view.getOptionVerticalZoomFactor());
					if (lockAspectRatio.get()) {
						view.setOptionHorizontalZoomFactor(factor * view.getOptionHorizontalZoomFactor());
					}
				}
			}
		});
		controller.getExpandCollapseVerticallyButton().disableProperty().bind(view.emptyProperty());

		findToolBar = FindReplaceTaxa.create(mainWindow, view.getUndoManager());
		findToolBar.setShowFindToolBar(false);
		controller.getvBox().getChildren().add(findToolBar);

		// FindReplaceUtils.setup(findToolBar, controller.getFindToggleButton(), true);

		view.viewTabProperty().addListener((v, o, n) -> {
			if (n != null) {
				controller.getvBox().getChildren().add(0, n.getAlgorithmBreadCrumbsToolBar());
			}
		});
		view.emptyProperty().addListener(e -> view.getRoot().setDisable(view.emptyProperty().get()));

		var undoManager = view.getUndoManager();

		view.optionDiagramProperty().addListener((v, o, n) -> undoManager.add("diagram", view.optionDiagramProperty(), o, n));
		view.optionPaneLabelProperty().addListener((v, o, n) -> undoManager.add("show tree names", view.optionPaneLabelProperty(), o, n));
		view.optionAveragingProperty().addListener((v, o, n) -> undoManager.add("node averaging", view.optionAveragingProperty(), o, n));
		view.optionJustifyLabelsProperty().addListener((v, o, n) -> undoManager.add("justify labels", view.optionJustifyLabelsProperty(), o, n));
		view.optionOrientationProperty().addListener((v, o, n) -> undoManager.add("orientation", view.optionOrientationProperty(), o, n));

		view.optionFontScaleFactorProperty().addListener((v, o, n) -> undoManager.add("font size", view.optionFontScaleFactorProperty(), o, n));

		{
			var sync = new Object();
			selectionChangeListener = e -> {
				if (e.wasAdded()) {
					RunAfterAWhile.applyInFXThreadOrClearIfAlreadyWaiting(sync, () -> {
						var taxon = e.getElementAdded();
						var v = tree.get().getTaxon2Node(mainWindow.getWorkingTaxa().indexOf(taxon));
						var node = view.getNodeShapeMap().get(v);
						controller.getScrollPane().ensureVisible(node);
					});
				}
			};
		}
		mainWindow.getTaxonSelectionModel().getSelectedItems().addListener(new WeakSetChangeListener<>(selectionChangeListener));

		SwipeUtils.setConsumeSwipes(controller.getAnchorPane());

		var qrImageView = new SimpleObjectProperty<ImageView>();
		QRViewUtils.setup(controller.getAnchorPane(), tree, () -> TreeNewickQR.apply(tree.get(), true, false, false, 4296), qrImageView, view.optionShowQRCodeProperty());

		Platform.runLater(this::setupMenuItems);
		update.accept(true);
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

	public void setupMenuItems() {
		var mainController = mainWindow.getController();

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

		mainController.getCutMenuItem().disableProperty().bind(new SimpleBooleanProperty(true));


		mainWindow.getController().getCopyNewickMenuItem().setOnAction(e -> {
			var tree = this.tree.get();
			if (tree != null)
				ClipboardUtils.putString(TreesUtils.toBracketStringWithComments(tree, true) + ";\n");
		});
		mainWindow.getController().getCopyNewickMenuItem().disableProperty().bind(view.emptyProperty());

		mainController.getPasteMenuItem().disableProperty().bind(new SimpleBooleanProperty(true));

		mainWindow.getController().getIncreaseFontSizeMenuItem().setOnAction(e -> view.setOptionFontScaleFactor(1.2 * view.getOptionFontScaleFactor()));
		mainWindow.getController().getIncreaseFontSizeMenuItem().disableProperty().bind(view.emptyProperty());
		mainWindow.getController().getDecreaseFontSizeMenuItem().setOnAction(e -> view.setOptionFontScaleFactor((1.0 / 1.2) * view.getOptionFontScaleFactor()));
		mainWindow.getController().getDecreaseFontSizeMenuItem().disableProperty().bind(view.emptyProperty());

		mainController.getZoomInMenuItem().setOnAction(controller.getExpandVerticallyButton().getOnAction());
		mainController.getZoomInMenuItem().disableProperty().bind(controller.getExpandVerticallyButton().disableProperty());

		mainController.getZoomOutMenuItem().setOnAction(controller.getContractVerticallyButton().getOnAction());
		mainController.getZoomOutMenuItem().disableProperty().bind(controller.getContractVerticallyButton().disableProperty());

		mainController.getZoomInHorizontalMenuItem().setOnAction(controller.getExpandHorizontallyButton().getOnAction());
		mainController.getZoomInHorizontalMenuItem().disableProperty().bind(controller.getExpandHorizontallyButton().disableProperty());

		mainController.getZoomOutHorizontalMenuItem().setOnAction(controller.getContractHorizontallyButton().getOnAction());
		mainController.getZoomOutHorizontalMenuItem().disableProperty().bind(controller.getContractHorizontallyButton().disableProperty());

		mainController.getSelectAllMenuItem().setOnAction(e -> {
			mainWindow.getTaxonSelectionModel().selectAll(mainWindow.getWorkflow().getWorkingTaxaBlock().getTaxa());
			//treeView.getSplitSelectionModel().selectAll(IteratorUtils.asList(BitSetUtils.range(1, treeView.getTreesBlock().getNsplits() + 1)));
		});
		mainController.getSelectAllMenuItem().disableProperty().bind(view.emptyProperty());

		mainController.getSelectNoneMenuItem().setOnAction(e -> {
			mainWindow.getTaxonSelectionModel().clearSelection();
			treePane.get().getEdgeSelectionModel().clearSelection();
		});
		mainController.getSelectNoneMenuItem().disableProperty().bind(mainWindow.getTaxonSelectionModel().sizeProperty().isEqualTo(0));

		mainController.getSelectInverseMenuItem().setOnAction(e -> mainWindow.getWorkflow().getWorkingTaxaBlock().getTaxa().forEach(t -> mainWindow.getTaxonSelectionModel().toggleSelection(t)));
		mainController.getSelectInverseMenuItem().disableProperty().bind(view.emptyProperty());

		mainController.setupSingleBidirectionalBinding(mainController.getShowScaleBarMenuItem().selectedProperty(), showScaleBar);
		mainController.getShowScaleBarMenuItem().disableProperty().bind(
				view.optionDiagramProperty().isEqualTo(TreeDiagramType.CircularCladogram)
						.or(view.optionDiagramProperty().isEqualTo(TreeDiagramType.TriangularCladogram))
						.or(view.optionDiagramProperty().isEqualTo(TreeDiagramType.RectangularCladogram)));

		mainController.setupSingleBidirectionalBinding(mainController.getShowQRCodeMenuItem().selectedProperty(), view.optionShowQRCodeProperty());
		mainController.getShowQRCodeMenuItem().disableProperty().bind(view.emptyProperty());

		disableUndoRedoWhileChangingOrientation();

		mainController.getRotateLeftMenuItem().setOnAction(controller.getRotateLeftButton().getOnAction());
		mainController.getRotateLeftMenuItem().disableProperty().bind(controller.getRotateLeftButton().disableProperty());
		mainController.getRotateRightMenuItem().setOnAction(controller.getRotateRightButton().getOnAction());
		mainController.getRotateRightMenuItem().disableProperty().bind(controller.getRotateRightButton().disableProperty());
		mainController.getFlipMenuItem().setOnAction(controller.getFlipHorizontalButton().getOnAction());
		mainController.getFlipMenuItem().disableProperty().bind(controller.getFlipHorizontalButton().disableProperty());

		mainController.getLayoutLabelsMenuItem().setOnAction(e -> updateLabelLayout());
		mainController.getLayoutLabelsMenuItem().disableProperty().bind(treePane.isNull().or(view.optionDiagramProperty().isNotEqualTo(TreeDiagramType.RadialPhylogram)));

		ExportUtils.setup(mainWindow, view.getViewTab().getDataNode(), view.emptyProperty());
	}

	public void updateLabelLayout() {
		if (treePane.get() != null)
			Platform.runLater(() -> treePane.get().updateLabelLayout(LayoutOrientation.valueOf(view.getOptionOrientation())));
	}

	public LongProperty updateCounterProperty() {
		return updateCounter;
	}

	public FindToolBar getFindToolBar() {
		return findToolBar;
	}

	@Override
	public boolean allowFindReplace() {
		return true;
	}

	@Override
	public ScrollPane getScrollPane() {
		return controller.getScrollPane();
	}
}
