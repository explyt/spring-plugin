/*
 * Copyright (c) 2026 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.view.details

import com.explyt.spring.test.ExplytJavaLightTestCase
import com.explyt.spring.test.TestLibrary
import com.explyt.spring.web.SpringWebBundle
import com.explyt.spring.web.view.EndpointsToolWindow
import com.explyt.spring.web.view.nodes.HttpMethodNode
import com.explyt.spring.web.view.details.ContractRowLines.lines
import com.explyt.spring.web.view.details.ContractRowLines.rowOf
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.Disposer
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.tree.TreeUtil
import java.awt.Component
import java.awt.Container
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.JScrollPane
import javax.swing.SwingUtilities
import javax.swing.tree.TreePath

class EndpointDetailsPanelTest : ExplytJavaLightTestCase() {

    override val libraries: Array<TestLibrary> = arrayOf(
        TestLibrary.springBootAutoConfigure_3_1_1,
        TestLibrary.springWebMvc_6_0_7,
    )

    private lateinit var panel: EndpointDetailsPanel

    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject(
            "com/example/DemoApplication.java", """
            package com.example;

            import org.springframework.boot.autoconfigure.SpringBootApplication;

            @SpringBootApplication
            public class DemoApplication {}
            """.trimIndent()
        )
        myFixture.addFileToProject(
            "com/example/PingController.java", """
            package com.example;

            import org.springframework.web.bind.annotation.*;

            @RestController
            public class PingController {
                @GetMapping("/ping")
                public String ping(@RequestParam String name) { return name; }

                @GetMapping("/pong")
                public String pong() { return "pong"; }
            }
            """.trimIndent()
        )
        panel = EndpointDetailsPanel(project, testRootDisposable)
    }

    override fun tearDown() {
        try {
            Disposer.dispose(panel)
        } finally {
            super.tearDown()
        }
    }

    fun testFirstOpenGivesTheEndpointTreeTheFullWidth() = withWindow { window, tree ->
        assertTreeOnly(window, tree)
    }

    fun testToolbarToggleUsesTheCurrentSelectionAndStopsUpdatingWhenHidden() = withWindow { window, tree ->
        tree.selectionPath = endpointPath(tree, "/ping")
        setDetails(window, true)
        val details = awaitContract(window, "/ping")
        details.selectedIndex = 1
        PlatformTestUtil.waitWithEventsDispatching(
            "Call chain must be rendered before hiding details",
            { lines(details.callChainTree) == listOf("PingController.ping(name)  CONTROLLER") },
            20
        )

        setDetails(window, false)
        assertTrue("Hiding details must dispose the old panel", Disposer.isDisposed(details))
        assertTreeOnly(window, tree)
        tree.selectionPath = endpointPath(tree, "/pong")
        assertEquals(endpointPath(tree, "/pong"), tree.selectionPath)
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion()
        assertTreeOnly(window, tree)
        assertFalse(lines(details.callChainTree).any { it.contains("PingController.pong(") })
        assertFalse(lines(details.contractTree).any { it == "GET /pong" })

        setDetails(window, true)
        val reopened = visibleDetails(window).single()
        assertNotSame(details, reopened)
        reopened.selectedIndex = 0
        awaitContract(window, "/pong")
    }

    fun testRefreshRestoresTheSelectedEndpointWhileDetailsAreHidden() = withWindow { window, tree ->
        tree.selectionPath = endpointPath(tree, "/pong")
        assertTreeOnly(window, tree)
        val oldModel = tree.model
        val refresh = descendants(window).filterIsInstance<ActionButton>()
            .single { it.presentation.text == "Refresh" }.action
        val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
        val event = AnActionEvent.createFromAnAction(refresh, null, "Endpoints", context)
        ActionUtil.performActionDumbAwareWithCallbacks(refresh, event)
        PlatformTestUtil.waitWithEventsDispatching(
            "Refresh must replace the tree model and restore the /pong selection",
            { tree.model !== oldModel && paths(tree, "/pong").singleOrNull()?.let { it == tree.selectionPath } == true },
            20
        )
        assertTreeOnly(window, tree)
        setDetails(window, true)
        try {
            awaitContract(window, "/pong")
        } finally {
            setDetails(window, false)
        }
    }

    fun testToolbarChoiceSurvivesWindowReconstruction() {
        withWindow { window, _ -> setDetails(window, true) }
        withWindow { window, _ ->
            try {
                assertEquals(1, visibleDetails(window).size)
                setDetails(window, false)
            } finally {
                val (action, event) = detailsToggle(window)
                if (action.isSelected(event)) setDetails(window, false)
            }
        }
        withWindow { window, tree -> assertTreeOnly(window, tree) }
    }

    fun testSingleClickSelectsWithoutOpeningAndDoubleClickOpensTheClickedEndpoint() = withWindow { window, tree ->
        val ping = endpointPath(tree, "/ping")
        tree.selectionPath = ping
        click(tree, ping, 1)
        assertEquals(ping, tree.selectionPath)
        assertTreeOnly(window, tree)
        try {
            val pong = endpointPath(tree, "/pong")
            val bounds = checkNotNull(tree.getPathBounds(pong))
            val x = bounds.x + bounds.width + 10
            val y = bounds.y + bounds.height / 2
            assertTrue("The blank point must be inside the tree", tree.contains(x, y))
            assertEquals(pong, tree.getClosestPathForLocation(x, y))
            clickAt(tree, x, y, null, 2)
            assertTreeOnly(window, tree)
            click(tree, pong, 2)
            awaitContract(window, "/pong")
        } finally {
            if (visibleDetails(window).isNotEmpty()) setDetails(window, false)
        }
    }

    fun testEnterOnTheEndpointTreeOpensDetailsForTheSelectedEndpoint() = withWindow { window, tree ->
        tree.selectionPath = endpointPath(tree, "/pong")
        assertTreeOnly(window, tree)
        try {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().redispatchEvent(
                tree, KeyEvent(tree, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, KeyEvent.VK_ENTER, '\n')
            )
            awaitContract(window, "/pong")
        } finally {
            if (visibleDetails(window).isNotEmpty()) setDetails(window, false)
        }
    }

    private fun withWindow(block: (EndpointsToolWindow, Tree) -> Unit) {
        val window = EndpointsToolWindow(project)
        Disposer.register(testRootDisposable, window)
        try {
            val tree = descendants(window).filterIsInstance<Tree>().first()
            PlatformTestUtil.waitWithEventsDispatching(
                "Both mapped endpoints must be present in the real endpoint tree",
                { paths(tree, "/ping").size == 1 && paths(tree, "/pong").size == 1 },
                20
            )
            window.setSize(1000, 800)
            layout(window)
            block(window, tree)
        } finally {
            Disposer.dispose(window)
        }
    }

    private fun layout(component: Container) {
        component.doLayout()
        component.components.filterIsInstance<Container>().forEach(::layout)
    }

    private fun descendants(component: Component): Sequence<Component> = sequence {
        yield(component)
        if (component is Container) component.components.forEach { yieldAll(descendants(it)) }
    }

    private fun paths(tree: Tree, path: String): List<TreePath> = (0 until tree.rowCount)
        .mapNotNull(tree::getPathForRow)
        .filter { (TreeUtil.getLastUserObject(it) as? HttpMethodNode)?.httpElement?.path == path }

    private fun endpointPath(tree: Tree, path: String): TreePath = paths(tree, path).single()

    private fun visibleDetails(window: EndpointsToolWindow): List<EndpointDetailsPanel> = descendants(window)
        .filterIsInstance<EndpointDetailsPanel>()
        .filter { panel -> generateSequence<Component>(panel) { it.parent }.all { it.isVisible } }
        .toList()

    private fun assertTreeOnly(window: EndpointsToolWindow, tree: Tree) {
        assertEquals("Details must not be visible", 0, visibleDetails(window).size)
        layout(window)
        val scroll = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, tree) as JScrollPane
        assertEquals("The endpoint scroll pane must span the window", window.width, scroll.width)
    }

    private fun detailsToggle(window: EndpointsToolWindow): Pair<ToggleAction, AnActionEvent> {
        val actions = descendants(window).filterIsInstance<ActionButton>().map { it.action }
            .filterIsInstance<ToggleAction>().filter { it.templatePresentation.text == "Show details" }.toList()
        assertEquals("The endpoint toolbar must expose one Show details toggle", 1, actions.size)
        val action = actions.single()
        val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
        return action to AnActionEvent.createFromAnAction(action, null, "Endpoints", context)
    }

    private fun setDetails(window: EndpointsToolWindow, selected: Boolean) {
        val (action, event) = detailsToggle(window)
        assertEquals("The toggle must start in the opposite state", !selected, action.isSelected(event))
        ActionUtil.performActionDumbAwareWithCallbacks(action, event)
        assertEquals("The toolbar action must change its selected state", selected, action.isSelected(event))
    }

    private fun awaitContract(window: EndpointsToolWindow, path: String): EndpointDetailsPanel {
        val visible = visibleDetails(window)
        assertEquals("Details must be visible for $path", 1, visible.size)
        val details = visible.single()
        PlatformTestUtil.waitWithEventsDispatching(
            "The visible contract must match $path",
            { lines(details.contractTree).firstOrNull() == "GET $path" },
            20
        )
        return details
    }

    private fun click(tree: Tree, path: TreePath, count: Int) {
        val bounds = checkNotNull(tree.getPathBounds(path))
        clickAt(tree, bounds.x + bounds.width / 2, bounds.y + bounds.height / 2, path, count)
    }

    private fun clickAt(tree: Tree, x: Int, y: Int, path: TreePath?, count: Int) {
        val listener = tree.mouseListeners.single { adapter ->
            adapter.javaClass.enclosingClass == com.intellij.ui.ClickListener::class.java &&
                adapter.javaClass.declaredFields.any { field ->
                    field.type == com.intellij.ui.ClickListener::class.java && field.trySetAccessible() &&
                        field.get(adapter)?.javaClass?.enclosingClass == EndpointsToolWindow::class.java
                }
        }
        var whenMillis = System.currentTimeMillis()
        for (clickCount in 1..count) {
            assertEquals(path, tree.getPathForLocation(x, y))
            fun event(id: Int) = MouseEvent(tree, id, whenMillis++, 0, x, y, clickCount, false, MouseEvent.BUTTON1)
            listener.mousePressed(event(MouseEvent.MOUSE_PRESSED))
            listener.mouseReleased(event(MouseEvent.MOUSE_RELEASED))
            listener.mouseClicked(event(MouseEvent.MOUSE_CLICKED))
        }
    }

    fun testSelectingAnEndpointShowsItsContractAfterTheBackgroundComputation() {
        assertEquals(SpringWebBundle.message("explyt.web.endpoints.details.empty"), panel.contractTree.emptyText.text)

        panel.show(rowOf(project, "/ping", "GET"))

        PlatformTestUtil.waitWithEventsDispatching(
            "The contract must be rendered",
            { panel.contractTree.rowCount > 0 },
            20
        )
        assertEquals(
            listOf("GET /ping", "Parameters", "  name  QUERY, java.lang.String, required", "Response  java.lang.String"),
            lines(panel.contractTree)
        )
    }

    fun testShowingARefreshedRowOfTheShownEndpointRecomputesItsContract() {
        panel.show(rowOf(project, "/ping", "GET"))
        PlatformTestUtil.waitWithEventsDispatching("The contract must be rendered", { panel.contractTree.rowCount > 0 }, 20)
        val controller = JavaPsiFacade.getInstance(project).findClass("com.example.PingController", GlobalSearchScope.projectScope(project))!!
        val documents = PsiDocumentManager.getInstance(project)
        WriteCommandAction.runWriteCommandAction(project) {
            val document = documents.getDocument(controller.containingFile)!!
            document.insertString(document.text.indexOf("@RequestParam String name"), "@RequestParam int page, ")
            documents.commitDocument(document)
        }

        panel.show(rowOf(project, "/ping", "GET"))

        PlatformTestUtil.waitWithEventsDispatching(
            "The refreshed contract must be rendered",
            { lines(panel.contractTree).any { it.startsWith("  page") } },
            20
        )
    }

    fun testSwitchingToCallChainTabLoadsTheSelectedEndpointAndClearsOnDeselection() {
        panel.show(rowOf(project, "/ping", "GET"))
        PlatformTestUtil.waitWithEventsDispatching("The contract must be rendered", { panel.contractTree.rowCount > 0 }, 20)
        val contract = lines(panel.contractTree)
        assertEquals(0, panel.callChainTree.rowCount)

        panel.selectedIndex = 1

        PlatformTestUtil.waitWithEventsDispatching("The call chain must be rendered", { panel.callChainTree.rowCount > 0 }, 20)
        assertEquals(listOf("PingController.ping(name)  CONTROLLER"), lines(panel.callChainTree))
        assertEquals(contract, lines(panel.contractTree))
        panel.selectedIndex = 0
        assertEquals(contract, lines(panel.contractTree))
        panel.selectedIndex = 1
        assertEquals(listOf("PingController.ping(name)  CONTROLLER"), lines(panel.callChainTree))

        panel.show(null)

        assertEquals(0, panel.callChainTree.rowCount)
        assertEquals(SpringWebBundle.message("explyt.web.endpoints.details.empty"), panel.callChainTree.emptyText.text)
        panel.selectedIndex = 0
        assertEquals(0, panel.contractTree.rowCount)
    }

    fun testClearingTheSelectionEmptiesThePane() {
        panel.show(rowOf(project, "/ping", "GET"))
        PlatformTestUtil.waitWithEventsDispatching("The contract must be rendered", { panel.contractTree.rowCount > 0 }, 20)

        panel.show(null)

        assertEquals(0, panel.contractTree.rowCount)
        assertEquals(SpringWebBundle.message("explyt.web.endpoints.details.empty"), panel.contractTree.emptyText.text)
    }
}
