package com.hexis.bi.ui.main.body

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hexis.bi.R
import com.hexis.bi.ui.base.BaseScreen
import com.hexis.bi.ui.components.AppTabSelector
import com.hexis.bi.ui.components.LightStatusBarIcons
import com.hexis.bi.ui.components.MedicalDisclaimerFooter
import com.hexis.bi.ui.main.body.components.BisInfoBottomSheet
import com.hexis.bi.ui.main.body.components.BodyProportionInfoBottomSheet
import com.hexis.bi.ui.theme.screenBackground
import com.hexis.bi.utils.constants.AnimationConstants
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BodyScreen(
    onHistoryClick: () -> Unit,
    onPhysiqueBalanceClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BodyViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LightStatusBarIcons()

    BaseScreen(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (state.showBisInfo || state.showBodyProportionInfo) {
                    Modifier.blur(dimensionResource(R.dimen.blur_dialog_backdrop))
                } else {
                    Modifier
                }
            )
            .screenBackground(),
        containerColor = Color.Transparent,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(Modifier.height(dimensionResource(R.dimen.spacer_s)))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = dimensionResource(R.dimen.padding_medium)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.body_screen_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    modifier = Modifier
                        .size(dimensionResource(R.dimen.icon_normalized))
                        .align(Alignment.Top),
                    onClick = onHistoryClick,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Transparent,
                    ),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_history),
                        contentDescription = stringResource(R.string.cd_body_history),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(dimensionResource(R.dimen.icon_medium)),
                    )
                }
            }

            Spacer(Modifier.height(dimensionResource(R.dimen.spacer_m)))

            AppTabSelector(
                tabs = BodyTab.entries,
                selectedTab = state.selectedTab,
                onTabSelected = viewModel::selectTab,
                tabLabel = { stringResource(it.labelRes) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = dimensionResource(R.dimen.padding_medium)),
            )

            when (state.selectedTab) {
                BodyTab.Stats ->
                    Spacer(Modifier.height(dimensionResource(R.dimen.spacer_xl)))

                BodyTab.Visual, BodyTab.MyBody, BodyTab.Compare -> Unit
            }

            AnimatedContent(
                modifier = Modifier.weight(1f),
                targetState = state.selectedTab,
                transitionSpec = {
                    fadeIn(tween(AnimationConstants.TAB_CONTENT_FADE_IN_MS)) togetherWith
                        fadeOut(tween(AnimationConstants.TAB_CONTENT_FADE_OUT_MS))
                },
                label = "bodyTabContent",
            ) { selectedTab ->
                Column(modifier = Modifier.fillMaxSize()) {
                    when (selectedTab) {
                        BodyTab.Stats -> Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = dimensionResource(R.dimen.padding_medium)),
                        ) {
                            StatsContent(
                                state = state,
                                onMassUnitChange = viewModel::selectMassUnit,
                                onPhysiqueBalanceClick = onPhysiqueBalanceClick,
                                onRetry = viewModel::retry,
                            )
                            Spacer(Modifier.height(dimensionResource(R.dimen.spacer_l)))

                            MedicalDisclaimerFooter()

                            Spacer(Modifier.height(dimensionResource(R.dimen.spacer_3xl)))
                        }

                        BodyTab.Visual -> VisualContent(
                            state = state.visual,
                            isMetric = state.isMetric,
                            onBodyPartSelected = viewModel::selectBodyPart,
                            onModeSelected = viewModel::selectMode,
                            onScanSelected = viewModel::selectVisualScan,
                            footer = { MedicalDisclaimerFooter() },
                            modifier = Modifier.weight(1f),
                        )

                        BodyTab.Compare -> CompareContent(
                            state = state.compare,
                            isMetric = state.isMetric,
                            onSelectLeftScan = viewModel::selectCompareLeftScan,
                            onSelectRightScan = viewModel::selectCompareRightScan,
                            onModeSelected = viewModel::selectMode,
                            onBodyPartSelected = viewModel::selectCompareBodyPart,
                            footer = { MedicalDisclaimerFooter() },
                            modifier = Modifier.weight(1f),
                        )

                        BodyTab.MyBody -> MyBodyContent(
                            visualState = state.visual,
                            proportionState = state.bodyProportion,
                            isMetric = state.isMetric,
                            onInfoClick = viewModel::showBodyProportionInfo,
                            footer = { MedicalDisclaimerFooter() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }

    if (state.showBisInfo) BisInfoBottomSheet(onDismiss = viewModel::dismissBisInfo)
    if (state.showBodyProportionInfo) {
        BodyProportionInfoBottomSheet(
            isFemaleProfile = state.bodyProportion.isFemaleProfile,
            onDismiss = viewModel::dismissBodyProportionInfo,
        )
    }
}
