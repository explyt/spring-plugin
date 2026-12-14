/*
 * Copyright (c) 2024 Explyt Ltd
 * SPDX-License-Identifier: Apache-2.0
 */

package com.explyt.spring.web.providers

import com.explyt.spring.core.statistic.StatisticActionId
import com.explyt.spring.core.statistic.StatisticService
import com.explyt.spring.web.SpringWebBundle
import com.explyt.spring.web.inspections.quickfix.AddEndpointToOpenApiIntention.EndpointInfo
import com.explyt.spring.web.util.OpenApiFileUtil
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import org.jetbrains.annotations.VisibleForTesting

class RunInSwaggerAction(
    private val resolvePreview: () -> Pair<List<EndpointInfo>, List<String>>?
) : AnAction({ SpringWebBundle.message("explyt.web.run.linemarker.swagger.title") }, AllIcons.RunConfigurations.TestState.Run) {
    constructor(endpointInfos: List<EndpointInfo>, servers: List<String>) : this({ endpointInfos to servers })

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return

        StatisticService.getInstance().addActionUsage(StatisticActionId.GUTTER_OPENAPI_CONTROLLER_OPEN_IN_SWAGGER)

        OpenApiFileUtil.INSTANCE.createAndShow(
            project,
            TextEditorWithPreview.Layout.SHOW_PREVIEW,
            resolvePreview
        )
    }

    @VisibleForTesting
    fun endpoints(): List<EndpointInfo> = resolvePreview()?.first.orEmpty()
}
