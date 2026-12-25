package com.nuvio.tv.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/** Restored scroll index for a Home row. A row saved at the start always starts at item 0,
 *  even when a refresh moved the old first item; scrolled rows keep their saved position. */
internal fun resolveHomeRowRestoredIndex(
    savedScrollIndex: Int,
    savedAnchorIndex: Int?
): Int {
    if (savedScrollIndex <= 0) return 0
    return (savedAnchorIndex ?: savedScrollIndex).coerceAtLeast(0)
}

/** What the user expects a Home row to show after its data changes. */
enum class HomeRowScrollIntent {
    /** The row shows its first item at the leading edge and should stay there. */
    Start,
    /** The user deliberately scrolled/focused another item, or returned to one; keep it there. */
    Preserve
}

/** Per-row alignment bookkeeping. The parent keeps it across row recycling so a refresh while
 *  the row is off screen is still reconciled when it comes back. */
data class HomeRowAlignmentState(
    val intent: HomeRowScrollIntent,
    val alignedFirstKey: String? = null,
    val correctionPending: Boolean = false
)

internal enum class HomeRowAlignmentDecision {
    NotReady,
    Preserve,
    Defer,
    RecordAtStart,
    CorrectToStart
}

/** Intent for a row seen for the first time.
 *
 *  Nonzero saved/restored displacement alone is not proof that the user navigated away from
 *  the start: a refresh can anchor the saved window to a displaced card. Prefer explicit
 *  prior navigation (a restored/pending focus target) and saved-anchor evidence. Only a row
 *  known to belong at the start returns [HomeRowScrollIntent.Start]; ambiguous positions
 *  protect the user's current position. Production callers must only pass saved focus/anchor
 *  values that actually came from saved state, never fresh defaults. */
internal fun initialHomeRowScrollIntent(
    savedScrollIndex: Int,
    savedScrollOffset: Int,
    restoredFirstVisibleIndex: Int,
    restoredFirstVisibleOffset: Int,
    hasSavedScrollState: Boolean = false,
    savedAnchorKey: String? = null,
    currentFirstKey: String? = null,
    savedFocusedItemKey: String? = null,
    savedFocusedItemIndex: Int = -1,
    pendingFocusRestoreIndex: Int = -1
): HomeRowScrollIntent {
    val savedIndex = savedScrollIndex.coerceAtLeast(0)
    val savedOffset = savedScrollOffset.coerceAtLeast(0)
    val restoredIndex = restoredFirstVisibleIndex.coerceAtLeast(0)
    val restoredOffset = restoredFirstVisibleOffset.coerceAtLeast(0)
    val anchorKey = savedAnchorKey?.takeIf { it.isNotBlank() }
    val focusedKey = savedFocusedItemKey?.takeIf { it.isNotBlank() }
    val firstKey = currentFirstKey?.takeIf { it.isNotBlank() }

    // Explicit prior navigation/restoration beyond the first card always wins, even if the
    // list is momentarily at zero while a focus restore is pending. One exception: a row
    // saved at the start whose focus was on the old first card, which a prepend has moved to a
    // nonzero index. That is inherited anchor movement, not user navigation away from start.
    val savedAtStart = savedIndex == 0 && savedOffset == 0
    val focusWasOnSavedOldFirst = focusedKey != null && anchorKey != null &&
        focusedKey == anchorKey &&
        (firstKey == null || anchorKey != firstKey)
    val inheritedOldStartFocus = savedAtStart && focusWasOnSavedOldFirst &&
        restoredOffset == 0
    if ((savedFocusedItemIndex > 0 || pendingFocusRestoreIndex > 0) &&
        !inheritedOldStartFocus
    ) {
        return HomeRowScrollIntent.Preserve
    }

    val atStart = savedAtStart && restoredIndex == 0 && restoredOffset == 0
    if (atStart) return HomeRowScrollIntent.Start

    val indexDisplaced = savedIndex > 0 || restoredIndex > 0
    val offsetOnly = !indexDisplaced && (savedOffset > 0 || restoredOffset > 0)
    // Index zero with a nonzero pixel offset can be a deliberate partial remote scroll or an
    // inherited shift. Without evidence about the index, protect the user's position.
    if (offsetOnly) return HomeRowScrollIntent.Preserve

    val hasCurrentFirstKey = firstKey != null
    val anchorIsCurrentFirst = anchorKey != null && hasCurrentFirstKey &&
        anchorKey == firstKey
    if (anchorIsCurrentFirst) return HomeRowScrollIntent.Start

    val focusAtStart = savedFocusedItemIndex == 0 || pendingFocusRestoreIndex == 0 ||
        (focusedKey != null && hasCurrentFirstKey && focusedKey == firstKey)

    if (anchorKey != null && hasCurrentFirstKey) {
        // The saved anchor resolves to a card other than the current first item. If the saved
        // window itself started at zero, a refresh moved that first card (prepend/anchor shift).
        if (savedAtStart) return HomeRowScrollIntent.Start
        // Focus sitting on the row's first card while the saved window is anchored elsewhere is
        // the signature of inherited displacement, not a deliberate scroll.
        if (focusAtStart) return HomeRowScrollIntent.Start
        // Focus on the anchored card confirms deliberate navigation; no confirmation is
        // ambiguous, so protect the user's position in both cases.
        return HomeRowScrollIntent.Preserve
    }

    // No usable saved anchor (missing or first key not known yet).
    if (focusedKey != null && hasCurrentFirstKey && focusedKey != firstKey) {
        return HomeRowScrollIntent.Preserve
    }
    if (focusAtStart) return HomeRowScrollIntent.Start
    // Saved evidence says the row was at the start before this restored displacement appeared.
    if (hasSavedScrollState && savedAtStart && restoredIndex > 0) {
        return HomeRowScrollIntent.Start
    }
    // Ambiguous inherited displacement without navigation or anchor evidence.
    return HomeRowScrollIntent.Preserve
}

/** Records explicit user navigation inside a row before a refresh can displace it. */
internal fun recordHomeRowUserFocus(
    alignments: MutableMap<String, HomeRowAlignmentState>,
    alignmentKey: String,
    itemIndex: Int
) {
    val intent = if (itemIndex <= 0) HomeRowScrollIntent.Start else HomeRowScrollIntent.Preserve
    val current = alignments[alignmentKey]
    if (current == null) {
        alignments[alignmentKey] = HomeRowAlignmentState(
            intent = intent,
            alignedFirstKey = null,
            correctionPending = false
        )
    } else if (current.intent != intent || current.correctionPending) {
        alignments[alignmentKey] = current.copy(
            intent = intent,
            correctionPending = false
        )
    }
}

internal fun decideHomeRowAlignment(
    intent: HomeRowScrollIntent,
    currentFirstKey: String?,
    itemCount: Int,
    hasMeasuredContent: Boolean,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    hasFocus: Boolean,
    focusRestorePending: Boolean,
    hasPendingFocusTarget: Boolean,
    scrollInProgress: Boolean
): HomeRowAlignmentDecision {
    if (itemCount <= 0 || currentFirstKey == null || !hasMeasuredContent) {
        return HomeRowAlignmentDecision.NotReady
    }
    if (intent == HomeRowScrollIntent.Preserve) {
        return HomeRowAlignmentDecision.Preserve
    }
    if (hasFocus || focusRestorePending || hasPendingFocusTarget || scrollInProgress) {
        return HomeRowAlignmentDecision.Defer
    }
    return if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) {
        HomeRowAlignmentDecision.RecordAtStart
    } else {
        HomeRowAlignmentDecision.CorrectToStart
    }
}

/**
 * Pure state transition for a collector snapshot. It doesn't perform any scrolling, so tests can
 * verify deferral, cancellation/interruption and resume bookkeeping without a Compose host.
 */
internal fun applyHomeRowAlignmentDecision(
    current: HomeRowAlignmentState,
    decision: HomeRowAlignmentDecision,
    currentFirstKey: String?,
    isDisplaced: Boolean
): HomeRowAlignmentState = when (decision) {
    HomeRowAlignmentDecision.NotReady -> current
    HomeRowAlignmentDecision.Preserve -> {
        if (current.correctionPending) current.copy(correctionPending = false) else current
    }
    HomeRowAlignmentDecision.Defer -> {
        if (isDisplaced && !current.correctionPending) {
            current.copy(correctionPending = true)
        } else {
            current
        }
    }
    HomeRowAlignmentDecision.RecordAtStart -> {
        if (current.alignedFirstKey != currentFirstKey || current.correctionPending) {
            current.copy(alignedFirstKey = currentFirstKey, correctionPending = false)
        } else {
            current
        }
    }
    HomeRowAlignmentDecision.CorrectToStart -> {
        if (!current.correctionPending) current.copy(correctionPending = true) else current
    }
}

/** A correction is only recorded as aligned after layout/identity/offset confirmation.
 *  Cancellation or an unconfirmed scroll keeps it pending for a later eligible snapshot. */
internal fun applyHomeRowCorrectionResult(
    current: HomeRowAlignmentState,
    expectedFirstKey: String?,
    confirmed: Boolean
): HomeRowAlignmentState =
    if (confirmed) {
        current.copy(alignedFirstKey = expectedFirstKey, correctionPending = false)
    } else {
        current.copy(correctionPending = true)
    }

/** Confirms successful alignment only after layout reports item 0 visible at index/offset 0.
 *  Visual protrusion from item padding, translation or focus scaling is outside this check. */
internal fun isHomeRowAtStartConfirmed(
    expectedFirstKey: String?,
    currentFirstKey: String?,
    itemCount: Int,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    firstVisibleLayoutIndex: Int?,
    scrollInProgress: Boolean
): Boolean =
    expectedFirstKey != null &&
        currentFirstKey == expectedFirstKey &&
        itemCount > 0 &&
        !scrollInProgress &&
        firstVisibleItemIndex == 0 &&
        firstVisibleItemScrollOffset == 0 &&
        firstVisibleLayoutIndex == 0

private data class HomeRowAlignmentSnapshot(
    val firstKey: String?,
    val itemCount: Int,
    val hasMeasuredContent: Boolean,
    val firstVisibleIndex: Int,
    val firstVisibleOffset: Int,
    val firstVisibleLayoutIndex: Int?,
    val hasFocus: Boolean,
    val focusRestorePending: Boolean,
    val hasPendingFocusTarget: Boolean,
    val scrollInProgress: Boolean
)

/**
 * Reconciles a Home row after data/layout settles and after ON_RESUME. A row that is meant to
 * be at the start is snapped back to index 0 / offset 0 only when it is displaced, unmeasured
 * or busy rows are deferred, and the row identity/eligibility is rechecked immediately before
 * the scroll. Success is recorded only after the scroll is confirmed; failures and
 * cancellations leave the correction pending for the next eligible event.
 */
@Composable
internal fun HomeRowAlignmentEffect(
    alignmentKey: String,
    listState: LazyListState,
    savedScrollIndex: Int,
    savedScrollOffset: Int,
    currentFirstKey: () -> String?,
    itemCount: () -> Int,
    hasFocus: () -> Boolean,
    focusRestorePending: () -> Boolean,
    hasPendingFocusTarget: () -> Boolean,
    alignments: MutableMap<String, HomeRowAlignmentState>,
    hasSavedScrollState: Boolean = false,
    savedAnchorKey: String? = null,
    savedFocusedItemKey: String? = null,
    savedFocusedItemIndex: () -> Int = { -1 },
    pendingFocusRestoreIndex: () -> Int = { -1 }
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeNonce by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeNonce++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val latestFirstKey = rememberUpdatedState(currentFirstKey)
    val latestItemCount = rememberUpdatedState(itemCount)
    val latestHasFocus = rememberUpdatedState(hasFocus)
    val latestFocusRestorePending = rememberUpdatedState(focusRestorePending)
    val latestPendingFocusTarget = rememberUpdatedState(hasPendingFocusTarget)
    val latestSavedScrollIndex = rememberUpdatedState(savedScrollIndex)
    val latestSavedScrollOffset = rememberUpdatedState(savedScrollOffset)
    val latestHasSavedScrollState = rememberUpdatedState(hasSavedScrollState)
    val latestSavedAnchorKey = rememberUpdatedState(savedAnchorKey)
    val latestSavedFocusedItemKey = rememberUpdatedState(savedFocusedItemKey)
    val latestSavedFocusedItemIndex = rememberUpdatedState(savedFocusedItemIndex)
    val latestPendingFocusRestoreIndex = rememberUpdatedState(pendingFocusRestoreIndex)

    fun initialIntentForCurrentPosition(): HomeRowScrollIntent =
        initialHomeRowScrollIntent(
            savedScrollIndex = latestSavedScrollIndex.value,
            savedScrollOffset = latestSavedScrollOffset.value,
            restoredFirstVisibleIndex = listState.firstVisibleItemIndex,
            restoredFirstVisibleOffset = listState.firstVisibleItemScrollOffset,
            hasSavedScrollState = latestHasSavedScrollState.value,
            savedAnchorKey = latestSavedAnchorKey.value,
            currentFirstKey = latestFirstKey.value.invoke(),
            savedFocusedItemKey = latestSavedFocusedItemKey.value,
            savedFocusedItemIndex = latestSavedFocusedItemIndex.value.invoke(),
            pendingFocusRestoreIndex = latestPendingFocusRestoreIndex.value.invoke()
        )

    LaunchedEffect(alignmentKey, listState, resumeNonce) {
        if (alignments[alignmentKey] == null) {
            alignments[alignmentKey] = HomeRowAlignmentState(
                intent = initialIntentForCurrentPosition(),
                alignedFirstKey = null,
                correctionPending = false
            )
        }
        var correctionInProgress = false
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            HomeRowAlignmentSnapshot(
                firstKey = latestFirstKey.value.invoke(),
                itemCount = latestItemCount.value.invoke(),
                hasMeasuredContent = layoutInfo.totalItemsCount > 0 &&
                    layoutInfo.visibleItemsInfo.isNotEmpty(),
                firstVisibleIndex = listState.firstVisibleItemIndex,
                firstVisibleOffset = listState.firstVisibleItemScrollOffset,
                firstVisibleLayoutIndex = layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.index,
                hasFocus = latestHasFocus.value.invoke(),
                focusRestorePending = latestFocusRestorePending.value.invoke(),
                hasPendingFocusTarget = latestPendingFocusTarget.value.invoke(),
                scrollInProgress = listState.isScrollInProgress
            )
        }.collect { snapshot ->
            val record = alignments[alignmentKey] ?: HomeRowAlignmentState(
                intent = initialIntentForCurrentPosition(),
                alignedFirstKey = null,
                correctionPending = false
            ).also { alignments[alignmentKey] = it }
            val decision = decideHomeRowAlignment(
                intent = record.intent,
                currentFirstKey = snapshot.firstKey,
                itemCount = snapshot.itemCount,
                hasMeasuredContent = snapshot.hasMeasuredContent,
                firstVisibleItemIndex = snapshot.firstVisibleIndex,
                firstVisibleItemScrollOffset = snapshot.firstVisibleOffset,
                hasFocus = snapshot.hasFocus,
                focusRestorePending = snapshot.focusRestorePending,
                hasPendingFocusTarget = snapshot.hasPendingFocusTarget,
                scrollInProgress = snapshot.scrollInProgress || correctionInProgress
            )
            val displaced = snapshot.firstVisibleIndex != 0 || snapshot.firstVisibleOffset != 0
            when (decision) {
                HomeRowAlignmentDecision.NotReady -> Unit
                HomeRowAlignmentDecision.Preserve,
                HomeRowAlignmentDecision.Defer,
                HomeRowAlignmentDecision.RecordAtStart -> {
                    val updated = applyHomeRowAlignmentDecision(
                        current = record,
                        decision = decision,
                        currentFirstKey = snapshot.firstKey,
                        isDisplaced = displaced
                    )
                    if (updated != record) alignments[alignmentKey] = updated
                }
                HomeRowAlignmentDecision.CorrectToStart -> {
                    val recheckState = alignments[alignmentKey] ?: record
                    val recheckFirstKey = latestFirstKey.value.invoke()
                    val recheckItemCount = latestItemCount.value.invoke()
                    val recheckLayoutInfo = listState.layoutInfo
                    val recheckDecision = decideHomeRowAlignment(
                        intent = recheckState.intent,
                        currentFirstKey = recheckFirstKey,
                        itemCount = recheckItemCount,
                        hasMeasuredContent = recheckLayoutInfo.totalItemsCount > 0 &&
                            recheckLayoutInfo.visibleItemsInfo.isNotEmpty(),
                        firstVisibleItemIndex = listState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                        hasFocus = latestHasFocus.value.invoke(),
                        focusRestorePending = latestFocusRestorePending.value.invoke(),
                        hasPendingFocusTarget = latestPendingFocusTarget.value.invoke(),
                        scrollInProgress = listState.isScrollInProgress || correctionInProgress
                    )
                    if (recheckDecision != HomeRowAlignmentDecision.CorrectToStart ||
                        recheckFirstKey != snapshot.firstKey
                    ) {
                        if (recheckDecision == HomeRowAlignmentDecision.Defer &&
                            !recheckState.correctionPending
                        ) {
                            alignments[alignmentKey] = applyHomeRowAlignmentDecision(
                                current = recheckState,
                                decision = HomeRowAlignmentDecision.Defer,
                                currentFirstKey = recheckFirstKey,
                                isDisplaced = true
                            )
                        }
                        return@collect
                    }
                    if (!recheckState.correctionPending) {
                        alignments[alignmentKey] = applyHomeRowAlignmentDecision(
                            current = recheckState,
                            decision = HomeRowAlignmentDecision.CorrectToStart,
                            currentFirstKey = recheckFirstKey,
                            isDisplaced = true
                        )
                    }
                    correctionInProgress = true
                    val confirmed = try {
                        listState.scrollToItem(0, 0)
                        isHomeRowAtStartConfirmed(
                            expectedFirstKey = recheckFirstKey,
                            currentFirstKey = latestFirstKey.value.invoke(),
                            itemCount = latestItemCount.value.invoke(),
                            firstVisibleItemIndex = listState.firstVisibleItemIndex,
                            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                            firstVisibleLayoutIndex = listState.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.index == 0 }?.index,
                            scrollInProgress = listState.isScrollInProgress
                        )
                    } catch (cancellation: CancellationException) {
                        // Lifecycle/effect cancellation (coroutine inactive) must be rethrown to
                        // preserve structured cancellation. A scrollToItem cancellation caused by
                        // a competing scroll while this collector is still active must not kill
                        // the collector: keep correction pending and allow a later snapshot.
                        val cancelledRecord = alignments[alignmentKey] ?: recheckState
                        if (cancelledRecord.intent == HomeRowScrollIntent.Start &&
                            !cancelledRecord.correctionPending
                        ) {
                            alignments[alignmentKey] = cancelledRecord.copy(correctionPending = true)
                        }
                        if (currentCoroutineContext()[Job]?.isActive == false) throw cancellation
                        false
                    } catch (_: Exception) {
                        false
                    } finally {
                        correctionInProgress = false
                    }
                    val afterRecord = alignments[alignmentKey] ?: recheckState
                    alignments[alignmentKey] = applyHomeRowCorrectionResult(
                        current = afterRecord,
                        expectedFirstKey = recheckFirstKey,
                        confirmed = confirmed
                    )
                }
            }
        }
    }
}
