/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.view

import com.explyt.spring.core.statistic.StatisticActionId.*
import com.explyt.spring.core.statistic.StatisticService
import com.explyt.spring.web.SpringWebBundle
import com.explyt.spring.web.SpringWebClasses.HTTP_METHOD_FILTER
import com.explyt.spring.web.loader.EndpointAccess
import com.explyt.spring.web.loader.EndpointExposure
import com.explyt.spring.web.loader.EndpointType
import com.explyt.spring.web.service.SpringWebEndpointsSearcher
import com.explyt.spring.web.view.details.EndpointDetailsPanel
import com.explyt.spring.web.view.nodes.EndpointNavigable
import com.explyt.spring.web.view.nodes.HttpMethodNode
import com.explyt.spring.web.view.nodes.RootEndpointNode

import com.intellij.icons.AllIcons
import com.intellij.ide.util.PropertiesComponent
import com.intellij.ide.util.treeView.AbstractTreeStructure
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPsiElementPointer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.JBColor
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.filterField.FilterField
import com.intellij.ui.filterField.FilterFieldAction
import com.intellij.ui.tree.AsyncTreeModel
import com.intellij.ui.tree.StructureTreeModel
import com.intellij.ui.tree.TreeVisitor
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import com.intellij.util.ui.tree.TreeUtil
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.lang.ref.SoftReference
import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath


class EndpointsToolWindow(private val project: Project) :
    SimpleToolWindowPanel(true),
    Disposable, DocumentListener {

    private val progressBar = JProgressBar()
    private val searchTextField: SearchTextField
    private val refreshButtonPresentation = Presentation()

    //private val treeModel: StructureTreeModel<AbstractTreeStructure>
    private val endpointTree: Tree
    private val splitter = OnePixelSplitter(false, DETAILS_PROPORTION_KEY, 0.6f)
    private val detailsPanel: EndpointDetailsPanel? get() = splitter.secondComponent as? EndpointDetailsPanel
    private val detailsPresentation = Presentation()

    @Volatile
    private var endpoints: SoftReference<List<EndpointElementViewData>>? = null

    private val httpTypeState = HashSet<String>()
    private val endpointTypeState = HashSet<EndpointType>()
    private val urlChanged = AtomicBoolean(false)

    init {
        this.preferredSize = Dimension(1080, 880)

        val borderPanel = BorderLayoutPanel()
        borderPanel.border = JBUI.Borders.customLine(JBColor.border(), 0, 0, 1, 0)

        endpointTree = Tree(DefaultTreeModel(DefaultMutableTreeNode()))
        val endpointTreeStructure = EndpointTreeStructure(RootEndpointNode(emptyList()))
        val treeModel = StructureTreeModel<AbstractTreeStructure>(endpointTreeStructure, this)
        endpointTree.setModel(AsyncTreeModel(treeModel, this))
        endpointTree.setRootVisible(false)
        treeModel.invalidateAsync()

        splitter.firstComponent = JBScrollPane(endpointTree)
        borderPanel.add(splitter)
        if (PropertiesComponent.getInstance(project).getBoolean(DETAILS_VISIBLE_KEY)) {
            splitter.secondComponent = EndpointDetailsPanel(project, this)
        }
        endpointTree.addTreeSelectionListener { detailsPanel?.show(selectedEndpoint()) }

        setContent(borderPanel)
        val toolBarPanel = JPanel(BorderLayout())
        val filterPanel = JPanel()
        filterPanel.layout = BoxLayout(filterPanel, BoxLayout.X_AXIS)
        filterPanel.add(createRefreshButton())
        filterPanel.add(createExpandsAll())
        filterPanel.add(createCollapseAll())
        filterPanel.add(createDetailsToggle())
        searchTextField = SearchTextField()
        searchTextField.text = ""
        searchTextField.textEditor.emptyText.text = "Search"
        filterPanel.add(searchTextField)
        filterPanel.add(createHttpTypeFilterActions())
        filterPanel.add(createEndpointTypeFilterActions())

        progressBar.isVisible = false
        toolBarPanel.add(filterPanel, BorderLayout.NORTH)
        toolBarPanel.add(progressBar, BorderLayout.SOUTH)

        toolbar = toolBarPanel
        searchTextField.addDocumentListener(this)

        addClickListeners()

        SwingUtilities.invokeLater { refreshData() }
    }

    private fun addClickListeners() {
        endpointTree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode != KeyEvent.VK_ENTER) return
                endpointTree.selectionPath?.let(::openEndpoint)
            }
        })
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean {
                endpointTree.getPathForLocation(event.x, event.y)?.let(::openEndpoint)
                return false
            }
        }.installOn(endpointTree)
    }

    private fun openEndpoint(path: TreePath) {
        if (TreeUtil.getLastUserObject(path) is HttpMethodNode) {
            endpointTree.selectionPath = path
            setDetailsVisible(true)
        }
        navigation(path)
    }

    private fun setDetailsVisible(visible: Boolean) {
        val panel = detailsPanel
        if (visible == (panel != null)) return
        if (panel == null) {
            splitter.secondComponent = EndpointDetailsPanel(project, this).apply { show(selectedEndpoint()) }
        } else {
            splitter.secondComponent = null
            Disposer.dispose(panel)
        }
        PropertiesComponent.getInstance(project).setValue(DETAILS_VISIBLE_KEY, visible, false)
        Toggleable.setSelected(detailsPresentation, visible)
        StatisticService.getInstance().addActionUsage(ENDPOINTS_TOOLWINDOW_DETAILS_TOGGLE)
    }

    private fun createDetailsToggle(): JComponent {
        val action = object : ToggleAction(
            SpringWebBundle.message("explyt.web.endpoints.details.show"), null, AllIcons.Actions.Preview
        ) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun isSelected(e: AnActionEvent) = detailsPanel != null
            override fun setSelected(e: AnActionEvent, state: Boolean) = setDetailsVisible(state)
        }
        detailsPresentation.copyFrom(action.templatePresentation)
        Toggleable.setSelected(detailsPresentation, detailsPanel != null)
        return ActionButton(action, detailsPresentation, "Endpoints", ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)
    }

    private fun selectedEndpoint(): EndpointElementViewData? =
        (TreeUtil.getLastUserObject(endpointTree.selectionPath) as? HttpMethodNode)?.httpElement

    private fun reselect(endpoint: EndpointRowKey) {
        TreeUtil.promiseSelect(endpointTree, TreeVisitor { path ->
            val node = TreeUtil.getLastUserObject(HttpMethodNode::class.java, path)
            if (node?.httpElement?.key == endpoint) TreeVisitor.Action.INTERRUPT else TreeVisitor.Action.CONTINUE
        })
    }

    private fun navigation(closestPathForLocation: TreePath?) {
        val lastUserObject = TreeUtil.getLastUserObject(closestPathForLocation)
        val navigable = (lastUserObject as? EndpointNavigable) ?: return
        // Schedule navigation on the EDT: invokeLater runs the action under a
        // write-intent read action, which is required since 253 to open a file
        // editor and at the same time covers PSI read access inside navigate().
        ApplicationManager.getApplication().invokeLater { navigable.navigate() }
    }

    private fun createRefreshButton(): JComponent {
        refreshButtonPresentation.text = "Refresh"
        refreshButtonPresentation.icon = AllIcons.Actions.Refresh

        return ActionButton(object : AnAction() {
            override fun actionPerformed(event: AnActionEvent) {
                StatisticService.getInstance().addActionUsage(ENDPOINTS_TOOLWINDOW_REFRESH)
                endpoints = null
                refreshData()
            }

        }, refreshButtonPresentation, "unknown", ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)
    }

    private fun createExpandsAll(): JComponent {
        val presentation = Presentation()
        presentation.text = "Expand All"
        presentation.icon = AllIcons.Actions.Expandall

        return ActionButton(object : AnAction() {
            override fun actionPerformed(event: AnActionEvent) {
                TreeUtil.expandAll(endpointTree)
            }

        }, presentation, "unknown", ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)
    }

    private fun createCollapseAll(): JComponent {
        val presentation = Presentation()
        presentation.text = "Collapse All"
        presentation.icon = AllIcons.Actions.Collapseall

        return ActionButton(object : AnAction() {
            override fun actionPerformed(event: AnActionEvent) {
                TreeUtil.collapseAll(endpointTree, 2)
            }

        }, presentation, "unknown", ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)
    }

    private fun createHttpTypeFilterActions(): JComponent {
        val actionGroup = DefaultActionGroup()
        actionGroup.add(FilterFieldAction {
            createHttpTypeFilter()
        })

        val actionToolbar = ActionManager.getInstance()
            .createActionToolbar("HttpType", actionGroup, true)
        actionToolbar.targetComponent = this
        return actionToolbar.component
    }

    private fun createHttpTypeFilter(): FilterField {
        val title: String = SpringWebBundle.message("explyt.web.endpoints.tool.filter.http.type")

        return (object : FilterField(title) {
            override fun buildActions(): Collection<AnAction> {
                return HTTP_METHOD_FILTER
                    .map { httpType ->
                        object : ToggleAction(httpType) {

                            override fun getActionUpdateThread(): ActionUpdateThread {
                                return ActionUpdateThread.BGT
                            }

                            override fun isSelected(event: AnActionEvent): Boolean {
                                return httpTypeState.contains(httpType)
                            }

                            override fun setSelected(event: AnActionEvent, state: Boolean) {
                                StatisticService.getInstance().addActionUsage(ENDPOINTS_TOOLWINDOW_HTTP_TYPE_FILTER)
                                if (state) httpTypeState.add(httpType) else httpTypeState.remove(httpType)
                                refreshData()
                            }

                        }
                    }
            }

            override fun getCurrentText() = ""
        })

    }

    private fun createEndpointTypeFilterActions(): JComponent {
        val actionGroup = DefaultActionGroup()
        actionGroup.add(FilterFieldAction {
            createEndpointTypeFilter()
        })
        val actionToolbar = ActionManager.getInstance()
            .createActionToolbar("EndpointType", actionGroup, true)
        actionToolbar.targetComponent = this
        return actionToolbar.component
    }

    private fun createEndpointTypeFilter(): FilterField {
        val title: String = SpringWebBundle.message("explyt.web.endpoints.tool.filter.endpoint.type")

        return (object : FilterField(title) {
            override fun buildActions(): Collection<AnAction> {
                return SpringWebEndpointsSearcher.getInstance(project)
                    .getLoadersTypes()
                    .map { endpointType ->
                        object : ToggleAction(endpointType.readable) {

                            override fun getActionUpdateThread(): ActionUpdateThread {
                                return ActionUpdateThread.BGT
                            }

                            override fun isSelected(event: AnActionEvent): Boolean {
                                return endpointTypeState.contains(endpointType)
                            }

                            override fun setSelected(event: AnActionEvent, state: Boolean) {
                                StatisticService.getInstance()
                                    .addActionUsage(ENDPOINTS_TOOLWINDOW_ENDPOINT_TYPE_FILTER)
                                if (state) endpointTypeState.add(endpointType) else
                                    endpointTypeState.remove(endpointType)

                                refreshData()
                            }

                        }
                    }
            }

            override fun getCurrentText() = ""
        })

    }

    override fun dispose() {
    }

    private fun onDocumentChange() {
        StatisticService.getInstance().addActionUsage(ENDPOINTS_TOOLWINDOW_SEARCH_TEXT)
        urlChanged.set(true)
        AppExecutorUtil.getAppScheduledExecutorService().schedule(
            {
                val isChanged = urlChanged.get()
                if (isChanged) {
                    ApplicationManager.getApplication().invokeLater { refreshData() }
                    urlChanged.set(false)
                }
            }, 1, TimeUnit.SECONDS
        )
    }

    override fun insertUpdate(e: DocumentEvent?) {
        onDocumentChange()
    }

    override fun removeUpdate(e: DocumentEvent?) {
        onDocumentChange()
    }

    override fun changedUpdate(e: DocumentEvent?) {
        onDocumentChange()
    }

    private fun refreshData() {
        refreshButtonPresentation.isEnabled = false

        progressBar.setIndeterminate(true)
        progressBar.isVisible = true
        endpointTree.emptyText.text = "Loading..."

        ReadAction.nonBlocking(Callable { getViewData() })
            .inSmartMode(project)
            .finishOnUiThread(ModalityState.current()) {
                val shownEndpoint = selectedEndpoint()?.key
                endpointTree.emptyText.text = "Nothing to show"
                val endpointTreeStructure = EndpointTreeStructure(RootEndpointNode(it))
                val treeModel = StructureTreeModel<AbstractTreeStructure>(endpointTreeStructure, this)
                endpointTree.setModel(AsyncTreeModel(treeModel, this))
                endpointTree.setRootVisible(false)
                treeModel.invalidateAsync()

                progressBar.setIndeterminate(false)
                progressBar.isVisible = false

                refreshButtonPresentation.isEnabled = true

                TreeUtil.expandAll(endpointTree)
                shownEndpoint?.let(::reselect)
            }
            .expireWith(this)
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun getViewData(): List<EndpointViewByType> {
        var endpointsLocal = endpoints?.get()
        if (endpointsLocal == null) {
            endpointsLocal = getAllEndpoints()
            endpoints = SoftReference(endpointsLocal)
        }
        val urlFilter = searchTextField.text ?: ""
        return EndpointsTreeData.byType(
            EndpointsViewFilter.apply(
                endpointsLocal, urlFilter, httpTypeState, endpointTypeState, EndpointsViewFilter.declaredBasePaths()
            )
        )
    }

    private fun getAllEndpoints(): List<EndpointElementViewData> {
        return SpringWebEndpointsSearcher.getInstance(project).getAllEndpoints()
            .flatMap(EndpointsTreeData::rowsOf)
    }
}

private const val DETAILS_VISIBLE_KEY = "explyt.endpoints.details.visible"
private const val DETAILS_PROPORTION_KEY = "explyt.endpoints.details.proportion"

data class EndpointElementViewData(
    val type: EndpointType,
    val psiPointer: SmartPsiElementPointer<PsiElement>,
    val classOrFileName: String,
    val method: String,
    val path: String,
    val exposure: EndpointExposure? = null,
    val access: EndpointAccess? = null,
    val application: String? = null,
) {
    val key: EndpointRowKey get() = EndpointRowKey(type, classOrFileName, method, path, application)
}

data class EndpointRowKey(
    val type: EndpointType,
    val classOrFileName: String,
    val method: String,
    val path: String,
    val application: String?,
)

data class EndpointViewWithContainerName(val classOrFileName: String, val list: List<EndpointElementViewData>)

data class EndpointViewByType(val type: EndpointType, val list: List<EndpointViewWithContainerName>)