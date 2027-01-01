# Validation coverage inventory (1.0.6)

Baseline: [Build 31](VALIDATION-BASELINE-1.0.5.md). All 145 Maven-reported test classes are categorized below by the most conservative applicable gate. Mixed classes stay in the stricter gate. The listed methods are representative behavior descriptions, not test selectors. No test is removed, and no platform deduplication is authorized by this inventory alone.

- **Unit/contract:** bounded deterministic behavior; sharing a fork or running only one platform still requires evidence.
- **Native integration:** filesystem, process, runtime, profile, OS or integration behavior; retain native matrix.
- **Toolchain/LSP/provisioning:** actual or synthetic server and toolchain behavior (including mixed classes); retain native matrix and required dependencies.
- **UI/keyboard/rendering:** editor/docks/dialogs/palettes/focus; retain native matrix, including when a subset is deterministic.
- **Package/update:** compatibility, trustworthy installation, rollback, native package integrity; retain release gates.

The existing shared-fork list is not a cross-platform deduplication list. In particular, PlatformTest exercises a Windows subprocess, JdkHomesTest checks filesystem layout, and TestExplorerTest runs real Gradle. All are retained per platform. ProjectReloadTest combines native wrapper selection, actual menus with dirty buffers, real Gradle dependency failures and actual Maven/Gradle + JDT completion. Before changing scheduling, measure individual methods and keep every real-tool and native check.

## Required previously fixed regressions

| Failure class | Retained check |
| --- | --- |
| Isolated PATH / Pyright discovery | PlatformTest, RunnerResolutionTest, LanguageServersTest, managed LSP smoke and pinned CLI setup |
| Secure path aliases and symlink denial | ActiveWebPreviewTest, ProjectEditSessionTest, WorkspaceSearchGuiTest, TestExplorerGuiTest, AppUpdaterTest |
| Extension provisioning with existing or missing tools | OfficialLanguageProvisioningTest, ExtensionProvisionerTest, ManagedLanguageServersTest and managed LSP smoke |
| Native consent/focus | CodexUiTest, CodexFullAccessTest, EditorTest, and Linux Xvfb + Openbox setup |
| Window restoration | WindowPreferencesTest exact size and bounded Linux origin only; preserve subsequent manual resizing |
| File locks and session safety | SessionRecoveryTest, ExtensionProfilesTest, PackageDesktopCleanupTest; dirty-buffer and stale edits preserved |

## Maven test class coverage


### Unit / contract (6 classes)

| Test class | Representative behavior (source method names) |
| --- | --- |
| [LspEditsTest](../src/test/java/ch/framedev/editor/LspEditsTest.java) | snippetAndImportUseOriginalDocumentPositions, tabStopsFollowParameterOrder, rejectInvalidOverlappingEdits |
| [SourceFormatterTest](../src/test/java/ch/framedev/editor/SourceFormatterTest.java) | coreFormatsPreserveStructure, documentationUsesActualLspMarkup, jsonStrictIndentationAndDuplicateKeys, yamlNamedAnchorsAndBlockScalars, xmlWhitespaceCdataAndExternalEntitiesSafe |
| [CodexActivityTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexActivityTest.java) | commandOutputStreamsInOrderWithoutRepeatingAggregate, finalOutputFallbackAndNewThread, filePlanAndPublicActivityOnly, interleavedCommandsKeepDistinctStableActivityKeys, controlsAndHugeOutputAreBounded |
| [CodexModelsTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexModelsTest.java) | availableOnlyAndLiteralServerModelIsPassedToRestrictedThread, uniqueAdvertisedDefaultOnly |
| [CustomLanguageTokenTest](../src/test/java/ch/framedev/syntax/CustomLanguageTokenTest.java) | retainsRuleOrderTransparentAnchorsAndRealDocumentOffsets |
| [DoubleShiftGestureTest](../src/test/java/ch/framedev/ui/DoubleShiftGestureTest.java) | repeatedPressesAndLongHoldAreNotTwoTaps, twoSeparateShortTapsTriggerOnce, chordAndFocusResetInvalidateGesture |

### Native integration (26 classes)

| Test class | Representative behavior (source method names) |
| --- | --- |
| [FrameLauncherTest](../src/test/java/ch/framedev/FrameLauncherTest.java) | buildsQuotedPathSafeSingleRelaunchWithoutGlobalEnvironmentChanges |
| [ProjectEditSessionTest](../src/test/java/ch/framedev/assistant/ProjectEditSessionTest.java) | temporaryCleanupFailureIsRetriedWithoutReopeningTransaction, failedCleanupCanBeRetriedAfterLockIsReleased, failedCleanupRefusesReplacedStagingRoot, reviewMultiFileAndNewFile, staleDirtyCancelledAndUnselectedFiles, confinedNoSecretsOrSymlinks, rollsBackFirstFileOnSecondWriteFailure, canonicalRootAliasPreservesRelativeSelectionAndRejectsInteriorLinks, generatedTestOutputNeverAppearsInReviewOrProject, selectedChangesOnlyAndFullReviewGuard, selectedWriteRollbackAndStaleSelectedFile |
| [JdkHomesTest](../src/test/java/ch/framedev/config/JdkHomesTest.java) | detectsExternalDistributionAndChoosesVersionCap, wrapperWinsAndResolvedExecutableWinsOverConfiguredHome, detectsGradleHomeWhenLauncherIsAShim |
| [MemorySettingsTest](../src/test/java/ch/framedev/config/MemorySettingsTest.java) | persistsAndValidatesSettings, leavesSystemHeadroomAndRecognizesManualLimits |
| [NativeServerCatalogTest](../src/test/java/ch/framedev/config/NativeServerCatalogTest.java) | pinnedCatalogHasSafeUniquePlatformEntries |
| [PlatformTest](../src/test/java/ch/framedev/config/PlatformTest.java) | shortcuts, desktopPath, windowsInheritedMixedCasePathIsNotLost |
| [PropertiesServerMigrationTest](../src/test/java/ch/framedev/config/PropertiesServerMigrationTest.java) | migrationPreservesCommentsOverridesAndLaterRemoval |
| [TestHomeIsolationTest](../src/test/java/ch/framedev/config/TestHomeIsolationTest.java) | surefireStartsWithDedicatedHome |
| [LanguageServerDiagnosticsTest](../src/test/java/ch/framedev/editor/LanguageServerDiagnosticsTest.java) | ignoresPendingEditsAndMalformedUrisButDeliversCurrentDiagnostics |
| [LanguageServerLifecycleTest](../src/test/java/ch/framedev/editor/LanguageServerLifecycleTest.java) | lastTabReleasesServerAndReopeningStillWorks |
| [LanguageServerRecoveryTest](../src/test/java/ch/framedev/editor/LanguageServerRecoveryTest.java) | crashRestartsAndRestoresOtherUnsavedBuffer, eofWhileChildAliveRestartsAndKillsOldProcess, repeatedStartupCrashesStopAfterBoundedRetries, obsoleteCompletionIsCancelledWithoutBlockingEventThread |
| [TextFileIOTest](../src/test/java/ch/framedev/editor/TextFileIOTest.java) | replacesTextAndCleansTemporaryFiles, createsNewFile, detectsExternalEditsWithIdenticalTimestamp, staleApprovalCannotOverwriteExternallyEditedOrNewlyCreatedFile |
| [WorkspaceCacheTest](../src/test/java/ch/framedev/editor/WorkspaceCacheTest.java) | clearsOnlySelectedWorkspaceCache, completionIsOneUnambiguousLine |
| [WorkspaceWatcherTest](../src/test/java/ch/framedev/editor/WorkspaceWatcherTest.java) | sameRootSubscribersShareMonitorAndClosingOneKeepsOtherAlive, deletingKnownDirectoryInvalidatesWithoutPretendingCoverageFailed, reportsChangedManifestWithoutScanningBuildOutputs, coalescesManifestBurstsAndKeepsFinalTypes, watchesPopulatedDirectoryMovedIntoProject |
| [CodexCancellationTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexCancellationTest.java) | cancelWhileTurnPendingReleasesStageWithoutBlockingEdtAndRetryAvailable, pendingRequestCompletesOnCloseWithoutWaitingForReaderEof |
| [CodexHistoryTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexHistoryTest.java) | multipleChatsRestoreAndIsolateByProfileAndProject, invalidEntriesAreNotOverwrittenAndStaleWritesFail, renameDeleteAreScopedAndRequireLatestRevision, pendingAndFailedTurnsAreNotReplayedAndContextIsBounded |
| [CodexReconnectTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexReconnectTest.java) | freshAutomaticConsentWarmsExistingAccountOnly, automaticInlineInitialConnectionDoesNotLoginOrTransmitSource, automaticInlineRecoversKnownConnectionLossOnceWithoutLoginLoop, explicitSendReconnectsOnlyOnceThenNormalChatRetainsConnection, noAccountOrChangedDraftDoesNotSendOrLogin, cancellingQueuedConnectionNeverSendsDraft |
| [CopilotHistoryInlineTest](../extensions/copilot/src/test/java/ch/framedev/extensions/copilot/CopilotHistoryInlineTest.java) | localHistorySeparatesAccountsProjectsAndChats, inlineContextAndResponseAreStrictlyBounded |

| [ExtensionProfilesTest](../src/test/java/ch/framedev/ui/ExtensionProfilesTest.java) | migratesLegacyAndPersistsIndependentCustomProfiles, preferencesInheritAndFollowAtomicProfileLifecycle, concurrentProfileHandlesCannotOverwriteNewManifest, staleProfileCopyCannotResurrectRevokedTrust, profileCommitFailsWithoutWaitingOrOverwritingWhileAnotherWriterOwnsLock, legacyMigrationAlsoRespectsProfileWriterLock, invalidManifestDoesNotFallBackToStaleLegacyTrust, profileSwitchUnloadsAndRestoresRealExtensionContributions, verifiedOfficialReplacementActivatesAndRollsBackFailedJar, customWorkbenchApiEditsDocumentStoresSettingsAndRemovesOwnedPanel |
| [GitHunkTest](../src/test/java/ch/framedev/ui/GitHunkTest.java) | stageAndUnstageIndividualHunkPreservesUnrelatedIndexAndDisk, unbornDetachedRenamedAndBinaryRemainSafe, sideBySideKeepsActualLineCoordinates, localRemoteOnlyFastForwardAndNonForceUpstreamPush, linkedWorktreeHunkChangesOnlyItsOwnIndex, separateHistoryFiltersAreInclusiveAndRejectInvalidDates, lexicalSpansAreSourceOnlyAndKeepIndependentDiffSides |
| [JavaProjectsTest](../src/test/java/ch/framedev/ui/JavaProjectsTest.java) | templates, validateBeforeCreating, localLibraries |
| [OwnedProcessTreeTest](../src/test/java/ch/framedev/ui/OwnedProcessTreeTest.java) | cancelsActualChildAndGrandchildButNotUnrelatedProcess |
| [SessionCaptureBenchmarkTest](../src/test/java/ch/framedev/ui/SessionCaptureBenchmarkTest.java) | captureUnchangedLargeDrafts |
| [SessionRecoveryTest](../src/test/java/ch/framedev/ui/SessionRecoveryTest.java) | latestPendingSnapshotWinsWithoutBlockingClose, malformedCurrentRecoversPreviousAndPreservesOriginalBytes, sessionExternalChangeKeepsExternalAndEmergencySnapshots, transientWindowsReaderDoesNotDivertNormalRecovery, sharingRetryNeverOverwritesConcurrentExternalChange, previousGenerationFailurePreservesLatestDirtyBuffers, sameTimestampExternalEditRestoresDraftAsDetachedBuffer, independentWindowDraftSurvivesAndRestoresIntoNextEditor, durableIdleSnapshotSurvivesForcedJvmTermination |
| [SessionsTest](../src/test/java/ch/framedev/ui/SessionsTest.java) | rejectsMalformedOrIncompleteRecoveryFile, handlesMissingFolderAndInvalidRecentPaths, readsLegacyAndRoundTripsPinAndDivider |
| [WorkspaceSearchTest](../src/test/java/ch/framedev/ui/WorkspaceSearchTest.java) | filtersCaseWholeWordGlobsDefaultsAndBinary, exactSelectedRegexGroupsFingerprintAndEncoding, incrementalCancellationLimitsAndZeroLength |

### Toolchain / LSP / provisioning (27 classes)

| Test class | Representative behavior (source method names) |
| --- | --- |
| [ManagedLanguageServersTest](../src/test/java/ch/framedev/config/ManagedLanguageServersTest.java) | acceptsOnlyPinnedRegistryPackages, unsupportedNativePlatformFailsWithActionableGuidance, metadataFailurePreservesOnlyCompatiblePinnedPatch |
| [ManagedPythonTest](../src/test/java/ch/framedev/config/ManagedPythonTest.java) | catalogSupportsSixPlatformsWithPinnedHashes, existingEnvironmentIsNeverOverwritten, portableDownloadCreatesAndRunsRealVirtualEnvironment |
| [ManagedToolDownloadsTest](../src/test/java/ch/framedev/config/ManagedToolDownloadsTest.java) | compactWindowsPackageNameRetainsFullDigestVerification, prefersExactArchitectureOverUniversalArtifact, refusesUnsafeArchivePaths, extractsPortableSevenZButRejectsTraversal, sha512AdapterRejectsWrongDigestAndInsecureURLs, realIsolatedNodeNpmAndMarksman |
| [ManagedToolchainServersTest](../src/test/java/ch/framedev/config/ManagedToolchainServersTest.java) | exactSupportedCommandsAndOfficialArchives, pinnedPortableRubyAndExplicitRuntimeSelection, nativeLauncherForwardsArgumentsAndPreservesPaths |
| [PythonPackageFixesTest](../src/test/java/ch/framedev/config/PythonPackageFixesTest.java) | offersOnlyUnambiguousPinsAndExplicitManifest, installsActualLocalWheelIntoExactVirtualEnvironment |
| [RunnerResolutionTest](../src/test/java/ch/framedev/config/RunnerResolutionTest.java) | configResourcesArePresent, windowsExtensions, windowsBatchPathsWithSpaces, windowsNpmWithStaleGuiPath, systemMaven |
| [LanguageServersTest](../src/test/java/ch/framedev/editor/LanguageServersTest.java) | jdtOpensLibraryMethodSource, realJdtRefreshesMavenDependency, realJdtRefreshesGradleDependency, javaPackageInitialization, bundledJdtUsesNativePlatformConfig, realJdtSuggestsProjectAndLibraryMethods, realPythonAndJavaScriptMethods, realPythonHtmlCssAndPhpExtensions, realPyrightReturnsHierarchicalDocumentSymbols, completionUsesCurrentTextAndUtf16Positions |
| [PropertiesLanguageServerTest](../src/test/java/ch/framedev/editor/PropertiesLanguageServerTest.java) | javaPropertiesSemantics, frameClientUsesBundledServer, realStdioCompletionDiagnosticsAndClose |
| [PythonInterpreterTest](../src/test/java/ch/framedev/editor/PythonInterpreterTest.java) | brokenLocalEnvironmentIsNotSilentlyReplaced, pyrightResolvesOnlyVirtualenvInstalledPackage |
| [CodexProtocolTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexProtocolTest.java) | editDefaultsToEntireEligibleProjectScopeAndExplainsConflict, catalogAndSandboxBoundaries, windowsMxcReadinessGuidanceAndNoLegacySetup, protocolDeniesUnsolicitedApprovalAndReadsAccount, additionalApprovalOnlyExactReadsAndManagedHosts, exactCommandApprovalIsOneTimeAndExplicitlyWarnsOfOutsideEffects, buildHintDistinguishesRestrictedVisibilityFromMissingMaven, verifiedMavenDistributionDirectoryCanStillBeOfferedForRead, exactOrdinaryFolderReadIsScopedToCurrentTurnAndFailsClosed, officialRuntimeNegotiatesWithoutAccountOrInference, toolFreeTurnUsesVerifiedThreadAndRetainsConnectionAfterRejection |
| [CopilotTest](../extensions/copilot/src/test/java/ch/framedev/extensions/copilot/CopilotTest.java) | noCredentialsInProviderEnvironment, reviewedEditsAndNoLiveMutationBeforeApproval, rejectsTraversalAndUnexpectedResponse, realCliProtocolWithoutUserCredentials |

| [NetCoreDbgArtifactsTest](../extensions/csharp/src/test/java/ch/framedev/extensions/csharp/NetCoreDbgArtifactsTest.java) | exactPlatformPins, explicitOverrideWinsWithoutProvision, missingDebuggerProvisionsPinnedArtifactsOnly |
| [DebuggerTest](../src/test/java/ch/framedev/ui/DebuggerTest.java) | inspectsOtherClassAndStepsOut, compactAndWideDebuggerLayout, mavenProjectDebugResolvesLibraryAndOutputDirectory, gradleProjectDebugResolvesDependencies |
| [ExtensionActivationSmokeTest](../src/test/java/ch/framedev/ui/ExtensionActivationSmokeTest.java) | enablingPythonInOpenEditorInstallsAndConnectsRealServer |
| [ExtensionApiContractTest](../src/test/java/ch/framedev/ui/ExtensionApiContractTest.java) | addedCapabilitiesUseDefaultMethodsAndThirdPartyExampleCompiles, upcoming105MethodsAreAdditiveAndOptionalDefaultsFailClosed |
| [ExtensionProvisionerTest](../src/test/java/ch/framedev/ui/ExtensionProvisionerTest.java) | provisionerRespectsToggleRunsOffEdtAndCanRetry |
| [FormatterActivationSmokeTest](../src/test/java/ch/framedev/ui/FormatterActivationSmokeTest.java) | formatterExtensionPreparesRuffBeforeDocumentOrFormat |
| [ManagedJavaRunTest](../src/test/java/ch/framedev/ui/ManagedJavaRunTest.java) | recognizesNestedModuleAndTestClass, toolbarRunsMavenMainAndSelectedTest, runsOnlyChosenTestClass |
| [OfficialLanguageProvisioningTest](../src/test/java/ch/framedev/ui/OfficialLanguageProvisioningTest.java) | explicitInstallAndEnableQueuesEveryManagedWebServerWithoutOpeningFiles |
| [ProjectReloadTest](../src/test/java/ch/framedev/ui/ProjectReloadTest.java) | selectsNestedDescriptorAndNormalWrapperTasks, actualExplorerAndEditorMenusPreserveDirtyBuffersAndUseSelectedBuildRoot, realGradleResolverOnlyChecksSelectedModuleAndFailsForUnresolvedDependency, actualMavenSavedDependencyReloadUpdatesJdtCompletion, actualGradleSavedDependencyReloadUpdatesJdtCompletion |
| [ProjectRunTest](../src/test/java/ch/framedev/ui/ProjectRunTest.java) | findsProjectAndMain, selectsNativeWrapper, nativePickerResultsAndRunTemplates, explicitProfilePathResolvesAndExecutesOnlyValidatedAbsoluteTools, runProfileValidatesEffectiveDirectoryArgsAndExplicitJavaHome, outlineFallbackGroupsClassMembers, windowsPickerResolvesRealShellPaths |
| [ProjectRunnerTest](../src/test/java/ch/framedev/ui/ProjectRunnerTest.java) | stagedLauncherConsumesPlanAndExplicitCleanupNeverDeletesUnownedFiles, realSequentialProcessesRespectWorkingDirectoryEnvironmentAndFailure |
| [StructuredLanguageServerTest](../src/test/java/ch/framedev/ui/StructuredLanguageServerTest.java) | freshEditorProvisioningAndSeparateSchemaServers |
| [TestExplorerGuiTest](../src/test/java/ch/framedev/ui/TestExplorerGuiTest.java) | testExplorerRunsRealJUnitAndShowsFailure, testExplorerTracksUnsavedSourceThroughAliasedProjectRoot, cancellingRealJUnitRunNeverShowsPass |
| [TestExplorerTest](../src/test/java/ch/framedev/ui/TestExplorerTest.java) | externalRelevanceFiltersBuildOutputButIncludesSourceAndDependencies, discoverAndPlanRealSelectors, reportsUseRealResultAndDoNotInventPasses, freshReportPathsAreIsolatedAcrossInvocations, truncatedDiscoveryFailsClosed, realGradleTestUsesIsolatedReports, pytestReportMatchesFunctionsAndClasses |
| [XmlLanguageServerSmokeTest](../src/test/java/ch/framedev/ui/XmlLanguageServerSmokeTest.java) | existingProfileAutomaticallyStartsRealXmlServerAndSchemaCompletion |
| [LuaRunnerExtensionTest](../examples/runner-extension/src/test/java/demo/LuaRunnerExtensionTest.java) | serviceMetadataAndSupportedModes, runnerPlansPreserveArgumentsEnvironmentAndWorkingDirectory, contributesTemplatesAndParsesCompilerDiagnostics, runsActualLuaAndChecksSyntax |

### UI / keyboard / rendering (78 classes)

| Test class | Representative behavior (source method names) |
| --- | --- |
| [AssistantTranscriptTest](../src/test/java/ch/framedev/assistant/AssistantTranscriptTest.java) | streamingMarkdownRoleAndDiffAreStyledWithoutHtmlOrExternalResources, streamedGfmTableIsAlignedStyledAndSelectableWithSafeInlineContent, narrowDockUsesLabelledRowsInsteadOfClippingOrMixingColumns, actionOutputIsCollapsedLiteralBoundedGroupedAndSeparateFromAnswer, expandedCodeCardContrastUsesActualPaintInLightAndDarkThemes, wrappedCodeAndLongActivityKeepWholeConversationWithinNarrowViewport, wheelWithZoomListenerAndStreamingPreserveReadingPositionAndFollowBottom, collapsedCommandCardsUseSingleVisualLinesAt320And440Pixels, taskListsAndNestedItemsRetainSemanticsAndVisualIndent |
| [AssistantTranscriptThemeTest](../src/test/java/ch/framedev/assistant/AssistantTranscriptThemeTest.java) | existingConversationRethemesEveryKindOfTextWithoutLosingSelectionOrDetails |
| [ProjectReviewDialogTest](../src/test/java/ch/framedev/assistant/ProjectReviewDialogTest.java) | realReviewButtonsSelectionCloseDiscardAndApply |
| [BuildSyntaxTest](../src/test/java/ch/framedev/editor/BuildSyntaxTest.java) | detectsBuildAndMarkupFilesWithoutChangingOrdinaryLanguages, xmlPreservesMarkupAndMultilineStateAndColorsMavenProperties, groovyGradleDslHighlightsBlocksCallsAndPropertiesButNotComments, kotlinGradleDslKeepsKotlinSyntaxAndThemedGradleSymbols |
| [CompletionPresentationTest](../src/test/java/ch/framedev/editor/CompletionPresentationTest.java) | serverMetadataPreservesActualTypeLabelsAndNeverGuesses, themedRendererPaintsReadableSingleRow, documentationFutureCancellationReachesWireRequest, realInlinePopupDisplaysMetadataAndAcceptsOriginalSelection |
| [DocumentTabRawReadTest](../src/test/java/ch/framedev/editor/DocumentTabRawReadTest.java) | rawFingerprintPreservesBomAndStrictUtf8 |
| [LocalSnippetsTest](../src/test/java/ch/framedev/editor/LocalSnippetsTest.java) | structuredVocabularyInheritsAndRejectsBadOptions, expandsLegacyAndStructuredWithRealIndentation, actualCompletionMovesTabStopsAndRestoresBinding |
| [SyntaxFormatsTest](../src/test/java/ch/framedev/editor/SyntaxFormatsTest.java) | commonAndDotfileFormats, phpAndEmbeddedHtmlUseThemeBackground |

| [CodexChangeSummaryTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexChangeSummaryTest.java) | realStagedReviewCountsAddedDeletedAndEmptyFiles, shortestEditCountsMatchReferenceLcsForRepeatedLines, patchFormatValidatedAndRepeatedFileReportsDoNotInventNetCounts, compactCardExpandsAndMarksUnknownAndNoReviewForLive, failedChatTurnDisplaysUsefulRealFailureAndNoChangeCard |
| [CodexChatLayoutTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexChatLayoutTest.java) | actualCompactPanelAtNarrowDockWidthAndReportedModel, combinedShortNarrowDockCanRevealEveryControlAcrossAllPalettes |
| [CodexContextAttachmentsTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexContextAttachmentsTest.java) | scopeAndCredentialChecksAndBoundedSnapshot, actualComposerSharesSelectedCodeOnlyAfterScopeConfirmation, openTabChooserSavedFileAndSnippetAreExplicitAndScopeBound, savedFileAndSnippetDisallowForbiddenPathsAndKnownCredentials, noProjectSnippetUsesToolFreeChatAndRequiresExplicitSharing |
| [CodexFullAccessTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexFullAccessTest.java) | explicitNamedProfileIsSeparateAndStrictlyVerified, realPickerAndCancelGrantNothingThenConfirmedFixtureUsesLiveRootAndResets |
| [CodexHistoryUiTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexHistoryUiTest.java) | realPanelReloadsAndSelectsChatsWithoutRestoringAccessGrant, historyDeleteDialogDeniesByDefaultAndDeletesOnlyAfterConfirmation |
| [CodexInitialOptionsTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexInitialOptionsTest.java) | accessIsSelectableOfflineAndModelListLoadsBeforeAnyPromptWithRetry, sandboxReadinessIsWindowsRestrictedEditOnlyEvenWithDarwinOsName |
| [CodexInlineTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexInlineTest.java) | boundedContextAndStrictInsertionResponse, automaticContextIsSmallAndBlocksSensitiveOrUnknownFiles, explicitUiConsentUsesToolFreeThreadEvenWhenFullAccessSelected, freshDefaultRequiresFirstUseConsentAndDeclinePersists, failureStatusDoesNotExposeRawServerMessage |
| [CodexReviewDialogTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexReviewDialogTest.java) | exactSeparatedHunksWithCrLfAndFinalLineChanges, largeUniqueAnchorsSeparateHunksAndRepeatedContentFallsBackHonestly, actualDialogNavigatesHunksExcludesDirtyAndAppliesOnlyReviewedWholeFile, applyRejectsChangesSinceReview |
| [CodexSettingsTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexSettingsTest.java) | optionsAreTakenFromReportedModelAndOnlyEffortChangesTurn, themedSettingsOnlyExposesSupportedControlsAndNeverGrantsAccess, actualExtensionHeaderOpensDedicatedSettings, everySettingsDescriptionWrapsAtActualViewportWidthWithoutClippedLastLine |
| [CodexThemeTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexThemeTest.java) | actualCodexPanelAndSettingsFollowAllBundledThemesWithoutConnecting |
| [CodexUiTest](../extensions/codex/src/test/java/ch/framedev/extensions/codex/CodexUiTest.java) | themeMatchedNarrowDockAndAllModalDecisions |
| [CopilotConsentTest](../extensions/copilot/src/test/java/ch/framedev/extensions/copilot/CopilotConsentTest.java) | unapprovedStatusDoesNotAccessProviderDataOrProvision, freshOpenAndExplicitCheckDoNotProvisionButApprovedOpenChecksStatus |
| [CopilotPanelReviewTest](../extensions/copilot/src/test/java/ch/framedev/extensions/copilot/CopilotPanelReviewTest.java) | reviewedSubsetFromActualPanelAndCloseRetainsProposal |
| [CopilotPanelTest](../extensions/copilot/src/test/java/ch/framedev/extensions/copilot/CopilotPanelTest.java) | chatEntryPointStreamsAndReportsError, settingsCommandRevokesAutomaticConsent |
| [CopilotThemeTest](../extensions/copilot/src/test/java/ch/framedev/extensions/copilot/CopilotThemeTest.java) | actualCopilotPanelUsesEveryBundledPaletteWithSyntheticProviderOnly |
| [InlineGhostRenderingTest](../src/test/java/ch/framedev/syntax/InlineGhostRenderingTest.java) | syntaxGhostPaintsOnlyEmptyCaretRowsInDarkAndLight |
| [LargeRainbowTest](../src/test/java/ch/framedev/syntax/LargeRainbowTest.java) | scansInBoundedChunksAndNeverPublishesStaleOffsets |
| [ActiveWebPaintTest](../src/test/java/ch/framedev/ui/ActiveWebPaintTest.java) | visibleNativePeerPaintsAndReparents |
| [ActiveWebPreviewTest](../src/test/java/ch/framedev/ui/ActiveWebPreviewTest.java) | siteOnlyServesTokenizedAllowlistedLocalFilesAndUnsavedBuffers, approvedRootAliasWorksButLinkedAssetsRemainDenied, nativeWebkitExecutesLocalScriptAndModernCssUnsaved |
| [ActiveWebTabSessionTest](../src/test/java/ch/framedev/ui/ActiveWebTabSessionTest.java) | sameBrowserPaintsAcrossWebTabsContentChangesAndNavigation |
| [AssistantRefreshGuiTest](../src/test/java/ch/framedev/ui/AssistantRefreshGuiTest.java) | realExtensionMultiFileApplyReloadsSameOpenTabsAndProtectsConflicts |
| [BufferedConsoleTest](../src/test/java/ch/framedev/ui/BufferedConsoleTest.java) | burstOutputIsBoundedCoalescedAndOldRunsCannotLeak, splitAnsiSequencesAreRemovedAndSelectionSurvivesStreaming |
| [CommandPaletteTest](../src/test/java/ch/framedev/ui/CommandPaletteTest.java) | ranksNamesCategoriesAndAcronymsAndExcludesDisabledActions, aliasesFuzzyCategoriesShortcutAndRecencyRemainDistinct, actionOpensPaletteAndInvokesSelectedExtensionCommand |
| [CoreFormatterEditorTest](../src/test/java/ch/framedev/ui/CoreFormatterEditorTest.java) | yamlIndentMigratesAndUsesSpacesForRealTabAndAutoIndent, statusPickerPersistsLanguageWidthsAppliesOpenTabsAndFormats, formatDocumentActionFormatsPomJsonAndYamlAndRejectsInvalidInput |
| [EditorMigrationGuiTest](../src/test/java/ch/framedev/ui/EditorMigrationGuiTest.java) | olderLayoutRestoresHelpAndNewActionsWithoutOverwritingCustomShortcuts |

| [EditorTest](../src/test/java/ch/framedev/ui/EditorTest.java) | explorerFileOperations, explorerContextMenu, validation, generic, legacyAndBundledThemes, syntaxColors, explorerZoom, runActiveFile, suggestions, terminalAndSettings, gui, workbench, javaDebug, extensionRegistersCommandAndTheme, stopsOwnedRunAndConfirmsExit, runConfigurationManagerSavesTemplate, themedProblemsStructureAndDebugPanels, configurationExplorerReturnsToProject, closeProjectReturnsToWelcome, formattingShortcut, changesView, libraryDefinitionOpensReadOnlyMethod, diagnosticHoverOffersRealJavaQuickFix, quickFixOffersMultipleImports, nativeLinuxCompletionAndTyping, semanticRenamePreviewAndReferences |
| [ExtensionAutomaticInlineSuggestionTest](../src/test/java/ch/framedev/ui/ExtensionAutomaticInlineSuggestionTest.java) | realTypingDebouncesAndTabAcceptsOnlyAVisibleCurrentSuggestion |
| [ExtensionConfigurationTest](../src/test/java/ch/framedev/ui/ExtensionConfigurationTest.java) | configurationMethodsAreAdditive, realJarCustomPanelOpensFromSettingsAndCommandAndClosesWithOwnership |
| [ExtensionConsoleTest](../src/test/java/ch/framedev/ui/ExtensionConsoleTest.java) | actualConsoleInputOutputAndOwnedCancellation, thirdPartyJarConsoleClosesOnDisableWithoutRemovingOtherTools |
| [ExtensionInlineSuggestionTest](../src/test/java/ch/framedev/ui/ExtensionInlineSuggestionTest.java) | methodsAreAdditive, actualExtensionPreviewOnlyAcceptsExplicitCurrentInsertionAndCancelsStaleRequests |
| [ExtensionIsolationTest](../src/test/java/ch/framedev/ui/ExtensionIsolationTest.java) | failingExtensionsCannotPreventHealthyStartupOrCleanup, manifestReadBenchmark, missingExtensionsForPreviouslyOmittedLanguagesAreActionable |
| [ExtensionSettingsTest](../src/test/java/ch/framedev/ui/ExtensionSettingsTest.java) | schemaValidation, actualManagerEditsJarSettingsAndRetainsAcrossDisable |
| [ExtensionSyntaxTest](../src/test/java/ch/framedev/ui/ExtensionSyntaxTest.java) | syntaxMethodIsAdditiveAndRejectsInvalidExtensionDefinitions, realExtensionJarRegistrationRefreshesDirtyOpenTabsAndRestoresPrecedence |
| [GitFeaturesTest](../src/test/java/ch/framedev/ui/GitFeaturesTest.java) | realRepositoryDiffHistoryAndConflict, dockDisplaysSelectedFileAndCommitDiff, actualDockFiltersAndStagesReviewedHunk, actualDiffUsesReadableSyntaxBackgroundAndSeparateHistoryControls, actualConflictDialogDisablesSaveUntilResolvedAndNeverStages, parsesRenamedPathsAndConflictCodes |
| [GitToolbarTest](../src/test/java/ch/framedev/ui/GitToolbarTest.java) | compactMenuDelegatesOnlyEnabledActionsAndRestoresWideControls, actualLeftDockRemainsUsableAndWideDockRestoresActions |
| [InteractiveOpenTest](../src/test/java/ch/framedev/ui/InteractiveOpenTest.java) | fileReadDoesNotBlockEdtAndQueuedOpensKeepOrder, lateOpenDoesNotReplaceDirtyCanonicalTabOrStealSelection, projectSwitchAndCloseRejectStaleWorkerResults |
| [InterfaceScaleTest](../src/test/java/ch/framedev/ui/InterfaceScaleTest.java) | supportedScalesAndInvalidFallback, actualMainStartupScalesWorkbenchAndPersistsReset |
| [LazyPreviewTest](../src/test/java/ch/framedev/ui/LazyPreviewTest.java) | platformPolicyDelaysOnlyMeasuredDesktopTargets, platformPreviewReadinessAndCurrentTheme |
| [LspLifecycleGuiTest](../src/test/java/ch/framedev/ui/LspLifecycleGuiTest.java) | repeatedProjectCloseAndLastTabReleaseOwnedServers |
| [LspRecoveryGuiTest](../src/test/java/ch/framedev/ui/LspRecoveryGuiTest.java) | editorContinuesTypingAndCompletionAfterServerCrash |
| [MarkdownPreviewTest](../src/test/java/ch/framedev/ui/MarkdownPreviewTest.java) | gfmCommonMarkAndInertSanitizedLinks, onlyBoundedRelativeLocalImagesAreDecoded, contextualModeSwitchingUnsavedBufferAndOffscreenThemes, previewPaintsApprovedLocalPixelsAndScrollsWideLiteralCode |
| [MemoryIndicatorTest](../src/test/java/ch/framedev/ui/MemoryIndicatorTest.java) | reportsActualHeapAndDocumentsScope |
| [MemoryUiLaunchTest](../src/test/java/ch/framedev/ui/MemoryUiLaunchTest.java) | opensMemorySettingsAndPersistsPreference |
| [NotificationToastVisibilityTest](../src/test/java/ch/framedev/ui/NotificationToastVisibilityTest.java) | actualLayeredWindowPaintAndDockVisibility |
| [NotificationsTest](../src/test/java/ch/framedev/ui/NotificationsTest.java) | editorAlertsAreActionableCoalescedAndDoNotBlockTyping |
| [OutlineCancellationTest](../src/test/java/ch/framedev/ui/OutlineCancellationTest.java) | replacesAndCancelsOutstandingSymbols |
| [OutlinePerformanceTest](../src/test/java/ch/framedev/ui/OutlinePerformanceTest.java) | smallOutlineAndFilterStillUpdateInSameEdtTurn, largeLexicalOutlineAndLatestFilterWorkWithoutLanguageServer, slowLargeOutlineCannotBlockEdtOrOverwriteNewerSmallDocument |
| [ProblemsThemeTest](../src/test/java/ch/framedev/ui/ProblemsThemeTest.java) | detachedClassicControlsAreRethemedBeforeLateOpenAndDockResize |
| [ProjectPerformanceTest](../src/test/java/ch/framedev/ui/ProjectPerformanceTest.java) | searchStreamsAndPreservesDirtyBuffers, boundedRankingMatchesOldOrdering, wideExplorerAndQuickOpenRemainResponsive |
| [PythonInterpreterGuiTest](../src/test/java/ch/framedev/ui/PythonInterpreterGuiTest.java) | languageExtensionsShowsBrokenProjectInterpreter |
| [QuickOpenTest](../src/test/java/ch/framedev/ui/QuickOpenTest.java) | ranksBasenamesBeforeFolderMatchesAndSupportsPathsAndCommands, boundedDeterministicAndCancelledEvenOnHugeCandidateSet, actualQuickOpenFuzzyFileAndCommandModeNeverAcceptsStaleRows, noSelectedProjectUsesOnlyOpenTabs |
| [RichCodeBlockTest](../src/test/java/ch/framedev/ui/RichCodeBlockTest.java) | actualRenderedFullWidthBackgroundPaddingLanguageAndCopyableCode |
| [RichNotificationsTest](../src/test/java/ch/framedev/ui/RichNotificationsTest.java) | safeMarkdownHtmlCssAndPlainLiteral, genuineExtensionJarPostsRichToastHistoryAndLifetimeProtectedAction |

| [RunnerContributionTest](../src/test/java/ch/framedev/ui/RunnerContributionTest.java) | markerAndTemplateContracts, workerHooksOrderedAndBounded, disablingRunnerInterruptsCooperativeEventCallback, actualEditorConfigAndPythonRunnerEvents, compiledAgainst102StillLoads |
| [SettingsDialogTest](../src/test/java/ch/framedev/ui/SettingsDialogTest.java) | searchMatchesMultipleTermsCaseInsensitively, searchableSettingsValidateBeforeSavingAndApplyCustomLayout, profilePreferencesApplyToActualEditorAndSurviveRestartWithoutChangingGlobalYaml |
| [StackedToolDockTest](../src/test/java/ch/framedev/ui/StackedToolDockTest.java) | realHiddenStackGroupsBothSidesTabsMenusDividersStateAndRestart |
| [StartupDeferredTest](../src/test/java/ch/framedev/ui/StartupDeferredTest.java) | hiddenOutlineIsDeferredAndFirstUseKeepsCurrentTheme |
| [StartupScreenTest](../src/test/java/ch/framedev/ui/StartupScreenTest.java) | displaysOnlyCompletedPhasesAndDisposes |
| [TabLayoutGuiTest](../src/test/java/ch/framedev/ui/TabLayoutGuiTest.java) | pinOrderSplitDirtyAndRestore |
| [ToolDockTest](../src/test/java/ch/framedev/ui/ToolDockTest.java) | toolMenuMovesExistingComponentAndRestoresPreferredPosition, pendingRunCanBeStoppedBeforeCompletionAndRetried, stoppingTerminalTerminatesOwnedChildAndParent, stagedRunnerPlansReleasedAfterRunCancelRejectionAndStartFailure, movingToolsDoesNotStopRunningTerminal, dragDropUsesVisibleSideZonesAndStructureCanReturnToExplorer, zoneHitTestsRejectCenterAndOutside, explorerAndToolsShareSidebarAndRecallResizedWidth, rerunsReuseFinishedTabsAndTerminalScrollbarsFollowTheme |
| [WhatsNewTest](../src/test/java/ch/framedev/ui/WhatsNewTest.java) | manualReleaseNotesActionRendersBundledChangelogInDarkAndLight, bundledNotesMatchExactBuildAndDoNotShowAnotherVersion |
| [WindowPreferencesTest](../src/test/java/ch/framedev/ui/WindowPreferencesTest.java) | nativeRestoreRequiresExactSizeAndOnlyLinuxOnePixelPositionTolerance, exactMonitorAndNegativeCoordinates, removedMonitorCentersAndDpiChangeClamps, partiallyOffscreenAndUnknownOldMonitor, nativeCascadeRepairIsLimitedToExactOffsetAndUnchangedDimensions, kdeWaylandDetectionDoesNotEnableOtherCompositors, atomicPreferencesAndCorruptionFallback, realEditorPersistsGeometryZoomAndCollapsedDock |
| [WorkbenchContributionTest](../src/test/java/ch/framedev/ui/WorkbenchContributionTest.java) | realJarContributesMultiplePanelsAndActions |
| [WorkbenchPaletteTest](../src/test/java/ch/framedev/ui/WorkbenchPaletteTest.java) | actualControlsAndSemanticPaletteSwitchAcrossAllBundledThemes, actualWorkbenchToolsAndSettingsRemainReadableAfterPaletteSwitch |
| [WorkbenchThemeTest](../src/test/java/ch/framedev/ui/WorkbenchThemeTest.java) | consistentScrollbarsAndRunActionsInCompactTools |
| [WorkbenchVisualGapsTest](../src/test/java/ch/framedev/ui/WorkbenchVisualGapsTest.java) | offscreenPopulatedToolsAndThemeServerDialogsAt125Percent, detachedAndLiveThemeRefreshRetainActualNavigationBindings |
| [WorkspaceNavigationGuiTest](../src/test/java/ch/framedev/ui/WorkspaceNavigationGuiTest.java) | actualWorkspaceSymbolsProblemsAndRecentLocations, closedFileLexicalFallbackRefreshesAfterDiskChange |
| [WorkspaceRefactorTest](../src/test/java/ch/framedev/ui/WorkspaceRefactorTest.java) | rangesAndOrdering, validatesWholeEditWithoutTouchingDisk, referenceContextAndOrdering, actualJavaMethodAndClassRename, javaTextOnlyRenameCompletesOnlyValidatedPublicTypeMove, javaMoveFallbackDoesNotTreatNestedTypeMethodOrCommentAsPublicTopLevelRename |
| [WorkspaceSearchGuiTest](../src/test/java/ch/framedev/ui/WorkspaceSearchGuiTest.java) | actualSearchReviewSelectiveApplyStaleBufferUndoAndEncoding, hiddenDockCanMoveReopenNavigateAndCancelOnProjectChange |
| [HelloExtensionTest](../examples/hello-extension/src/test/java/demo/HelloExtensionTest.java) | discoveryMetadataAndCommands, greetingPanelLoadsAndPersistsSettings, consoleInputAndCloseReleaseOwnedResources, typedSettingControlsFileLifecycleOutput |

### Package / update (8 classes)

| Test class | Representative behavior (source method names) |
| --- | --- |
| [ExtensionExampleJarLifecycleTest](../src/test/java/ch/framedev/ui/ExtensionExampleJarLifecycleTest.java) | actualHelloAndLuaExampleJarsEnableDisableAndSwitchProfile, providerCompiledAgainstLegacyApiSubsetLinksToCurrentHost |
| [ExtensionMetadataTest](../src/test/java/ch/framedev/ui/ExtensionMetadataTest.java) | compatibilityBoundsAndLegacy, verifiedUpdateMetadataRejectsOtherIdentityAndIncompatibleVersion, indexMatchesOfficialAssetAndFiltersCompatibility, stableAssetMigrationAndCustomIdentity |
| [OfficialExtensionAdoptionTest](../src/test/java/ch/framedev/ui/OfficialExtensionAdoptionTest.java) | exactLegacyOnlyAndNoAmbiguousDuplicatesOrSymlinks, changedHashRejectedBeforeNetwork |
| [OfficialExtensionBrowserTest](../src/test/java/ch/framedev/ui/OfficialExtensionBrowserTest.java) | readableVersionSeparators, actualBrowserSearchAndFilter, localInventoryDistinguishesVersionsAndCustomAliases, catalogFailureDisablesInstallAndInstalledCompatibilityIsIndependent, reviewedDigestAndProfileCannotBeSwapped, installationRollsBackWhenAnotherWindowChangesTrust, verifiedLiveCatalogInstallsEnablesAndUninstalls |
| [OfficialExtensionUpdatesTest](../src/test/java/ch/framedev/ui/OfficialExtensionUpdatesTest.java) | exactOfficialDigestAndOlderReleaseRequired, profileTrustMigrationNeverEnablesDisabledOrChangedProfile, checksumMismatchNeverAcceptsStagedJar, verifiesActualPublishedReleaseUpdate |
| [PublishedUpdateSmokeTest](../src/test/java/ch/framedev/ui/PublishedUpdateSmokeTest.java) | realStartupUpdatesPublishedAdaptersAndRegistersRunners |
| [AppUpdaterStageTest](../src/test/java/ch/framedev/update/AppUpdaterStageTest.java) | stableOnlyAndCompatibleChecksumManifestSelection, checksumAndTransportFailureNeverChangeInstalledImage, stagedPackageVersionSelfTestDiscardInstallAndRollback, helperCancellationWinsEvenWithProceedAndWrongOwnerNeverRuns, officialLatestMetadataWithoutDownloadingOrInstalling |

| [AppUpdaterTest](../src/test/java/ch/framedev/update/AppUpdaterTest.java) | versionsAndChecksums, rejectsTraversal, swapsTwoVersionsAndRestoresWorkingVersionOnFailure, embeddedVersionMustBeExact, signedMacBundleRoundTrip, macArchiveTraversalRejectedBeforeNativeExtraction, macArchiveEscapingLinkRejectedBeforeExtraction, canonicalizesAncestorAliasesButRejectsSymlinkedApp |

## Non-Maven release checks

| Check | Category / coverage |
| --- | --- |
| `scripts/ManagedLspSmoke.java` | Real server provision, completion, version switch |
| `scripts/AiDockSmoke.java` | Actual packaged AI extension panels, no personal login |
| `scripts/RunnerSmoke.java` / `RunnerUiRegression.java` | Native real runner, ownership, UI |
| `scripts/PackageDesktopCleanupTest.java` | Windows locked-file cleanup |
| `scripts/test_dependency_repair.py` | Isolated dependency repair and force-refresh |
| `scripts/test_release_metadata.py` | Required assets, digest/metadata/archive safety, license |
| `scripts/test_cleanup_release_drafts.py` | Delete only appropriate abandoned failed drafts |
| `scripts/test_ci_test_summary.py` | Redacted failure diagnostics |
| `scripts/test_compare_workbench.py` | Fingerprint, strict metrics and comparison medians |
| `scripts/test-linux-desktop-entry` | Native desktop-entry installation checks |
| Native archive verification and release publication | Build native package, archive integrity, complete matrix, checksum manifest |

Classification does not change the current workflow. Any changed-area fast check must fail closed for an unclassified source change and may never substitute for full release validation.



## First local fast-validation path

Run from the checkout with JDK 25, Python 3 and Maven available:

```sh
python -B scripts/fast_validate.py --base HEAD --plan
python -B scripts/fast_validate.py --base HEAD
```

Compare against an earlier commit with `--base <commit>` to include committed work. The script checks staged, unstaged, deleted, renamed and untracked nonignored paths. It compiles the complete core, runs four reviewed baseline classes and adds explicitly mapped changed-area regression classes. The initial map covers LSP edits, source formatting, custom syntax, double Shift, extension metadata and native-server catalog. Unmapped source, dependency, workflow, configuration and other changes return exit 2, requiring full native validation. A missing test source, missing report, zero tests or any skipped/failed/error case fails the fast check. Unique output directories avoid stale reports and keep the per-class fork/profile isolation intact.

Windows, JDK 25.0.5.1: first clean-output compile and run passed 14 Maven cases, 0 skipped/failures/errors, plus 7 policy checks, in 26.86 seconds end to end (Maven 21.416s). Actual comparison against HEAD^ correctly refused the unreviewed CHANGELOG.md change. This is a smaller feedback workload, **not** a full-suite speed comparison. Real native-area checks and cross-platform timing validation remain open. No change to the existing release workflow; no tests removed. Do not treat a successful fast run as release authorization.

## Independent GitHub fast feedback and full release

- `.github/workflows/fast-validation.yml`: read-only Ubuntu quick check on source/tooling pushes to roadmap branches, and manual invocation once the workflow is on the default branch. Default smoke mode compiles and executes the fixed 14-case baseline plus policy tests; it intentionally makes no whole-change or release coverage claim. Changed-area mode requires a comparison commit, runs reviewed additional regressions and refuses unreviewed changes. Native GUI prerequisites are prepared only for that mode.
- Existing Desktop packages workflow still builds and runs every required test on Windows, macOS and Ubuntu for a final release, including real toolchain/LSP, native GUI and archive gates. The new workflow cannot publish. The only desktop workflow modification is a non-gating sanitized timing summary (4 Python tests passed); structure parsed locally with the existing SnakeYAML parser. Branch release creation is explicitly restricted to main. The first push-triggered smoke workflow requires hosted verification.
- Local smoke mode: 14/14 Maven plus 7/7 policy tests passed, 19.83s including fresh compilation and verification. Current workflow and ReloadTest changes are intentionally refused by changed-area mode (exit 2). Both modes retain full-release requirement.

## JVM reuse candidate comparison

Windows, 2027-01-01: same 15 classes (45 identical testcase identifiers, zero failures/errors/skips), isolated build homes. Existing 11 reusable classes plus candidates FrameLauncherTest, WorkspaceSearchTest, ExtensionApiContractTest and WorkspaceCacheTest. Default execution: 15 distinct JVM launch commands, Maven compile+test 37.695s, summed testcase durations 14.574s. Explicit reusable execution: one JVM launch command, compile+test 21.576s, summed testcase durations 6.439s. Real Gradle TestExplorer fixture ran in both. Its 10.72s versus 3.97s duration indicates warm-cache confounding. This is promising evidence for reduced JVM starts, not a reliable release-wall-time speedup. Repeat with comparable cache/ordering and confirm native Mac/Linux before expanding the default release reuse list. No test is removed.

## Hosted first branch smoke, 2027-01-01

[Fast validation #1](https://github.com/frame-dev/Frame-Editor/actions/runs/53173141759), source `827b66a181b58698824d44a05e995762b0dc8649`, roadmap/1.0.6. Ubuntu hosted job complete success. 14 Maven tests plus 7 Python policy tests, zero failures/errors/skips. Check 19.57s including compilation; Maven 14.976s; job log span approximately 31s including setup and cleanup. No release assets, no draft/tag/publication, no changes to main. Changed-area mode remains opt-in and refuses unknown coverage; full native release remains mandatory.

## Isolated integration fork experiment

Windows local pair, JDK 25.0.5.1 and Gradle 9.2.1, real pinned/installed language CLI dependencies required. Six reviewed non-visible-UI classes: ManagedLanguageServersTest, LanguageServerLifecycleTest, LanguageServerRecoveryTest, LanguageServersTest, PropertiesLanguageServerTest, WorkspaceWatcherTest. Serial 26/26 and parallel 26/26 with identical testcase identifiers, zero failure/error/skip, six separate JVM launches in each mode. Serial one test-home slot, parallel two distinct isolated home slots. Real JDT Maven/Gradle refresh, Pyright, HTML/CSS/PHP completion, eight lifecycle starts with zero survivors, watcher and crash recovery passed. Clean compile + test: serial 1m42s, parallel 1m23s. One local pair is promising, not a platform-wide speedup claim.

The opt-in Maven parallel-integration-experiment profile is not bound to the standard lifecycle. A read-only branch workflow compares identical cases on Ubuntu, macOS and Windows in alternate order, measuring the actual Surefire invocations and checking homes/case identities. No release or archive upload. Native proof remains pending; default release still runs all cases unchanged.

### Hosted parallel proof and integrated schedule

[Integration fork comparison #1](https://github.com/frame-dev/Frame-Editor/actions/runs/53174001294), exact SHA `46baa5c8afe7e4c6fc2c9bdbc0196a60f2d929cf`. All three native jobs passed with 26 identical real cases in each order, six separate JVM launches and two isolated home slots in parallel. Surefire invocation wall times (excluding test compilation): Windows 66.28s serial / 59.39s parallel; Ubuntu 80.86s / 64.46s; macOS 104.78s / 84.71s. Windows and macOS ran parallel-first; Ubuntu serial-first. All three were faster in this pair, with the usual cold/warm variation caveat. The separate fast check #2 also passed.

The standard full-suite profile now excludes exactly the union of the 11 reusable classes and six parallel classes from the original serial execution. The reusable phase still runs its 37 original cases; the parallel phase runs the original 26 with two isolated home slots and separate JVM per class. Explicit -Dtest stays serial by default. Three scheduling policy checks and seven fast-policy checks passed locally; actual Maven effective models verify the parallel phase binds only in full-suite mode. GUI/focus and remaining native tests stay serial. Full integrated native matrix validation and same-case inventory comparison remain required before the item is checked.

Integrated schedule commit `dd63ad273ca3044a3bb37ae2593b3361b13692aa`: [hosted smoke #3](https://github.com/frame-dev/Frame-Editor/actions/runs/53175236775) passed 14 Maven + 10 policy cases, no skipped/failure/error, 28.71s. Separate native Apple Silicon Mac smoke from the exact shallow checkout and bundled JDK 25.0.5.1 passed the same 14+10 cases in 10.99s, with no visible editor window. [Full validation, not release](https://github.com/frame-dev/Frame-Editor/actions/runs/53175262337) completed with the changelog metadata failure described below. Additional [fork comparison](https://github.com/frame-dev/Frame-Editor/actions/runs/53175236748) completed successfully. Scope remains all final native cases, no release on development branches.

### Full-matrix validation metadata correction

[Run 53175262337](https://github.com/frame-dev/Frame-Editor/actions/runs/53175262337) stopped in the isolated serial phase on each platform: 306 cases, one error in `WhatsNewTest`, conditional skips 10 Windows/Linux and 12 macOS. The separate six-class fork comparison passed on all three platforms ([run 53175236748](https://github.com/frame-dev/Frame-Editor/actions/runs/53175236748)). The validation run used Build 32 while the unchanged 1.0.5 POM and bundled published changelog described Build 31. The exact-version dialog correctly rejected the mismatched notes. Validation-only runs now choose matching published metadata if there is no corresponding development changelog; development headings use the actual run number, and release/artifact modes still use their actual run number. A missing matching section fails closed. The application and all Java assertions remain unchanged. Mac: both WhatsNewTest cases passed with the selected metadata; 10 release metadata and 3 scheduling policy tests also passed. Full rerun required before checking off item 1.5. No release or upload was made.

### Repeated comparable fork measurements (item 1.6 preparation)

Both hosted comparison runs executed the same 26 testcase identities per mode on each platform, with six distinct JVM invocations and two isolated home slots in parallel. No failures, errors or skips. Values are actual Surefire phase wall time, excluding compilation; not whole-release wall time.

| Platform | First serial → parallel | Second serial → parallel | Mean relative reduction |
| --- | ---: | ---: | ---: |
| Windows | 66.28 → 59.39 s | 66.51 → 60.19 s | 9.9% |
| macOS | 104.78 → 84.71 s | 90.84 → 74.01 s | 18.8% |
| Ubuntu | 80.86 → 64.46 s | 81.61 → 65.54 s | 20.0% |

[Corrected full-matrix validation](https://github.com/frame-dev/Frame-Editor/actions/runs/53179288523) uses source `f10bd48377a74162d29a0676230df1a49407e21a`, validation-only metadata and the integrated full schedule, with release creation skipped. The full run completed successfully on all three native platforms. All class-level case counts, failures, errors and skipped counts match the Build31 inventory exactly (phase reallocation excluded from class identity). All native packaging, LSP, official extension, runner and archive checks passed; release preparation, upload and publication were skipped. Item 1.5 is complete; item 1.6 remains open for timing investigation.

### Verified full-matrix coverage (item 1.5 complete)

| Platform | Class executions | Cases | Passed | Conditional skips | Errors/failures |
| --- | ---: | ---: | ---: | ---: | ---: |
| Windows | 143 | 447 | 436 | 11 | 0 |
| macOS | 143 | 447 | 433 | 14 | 0 |
| Ubuntu | 145 | 455 | 442 | 13 | 0 |
| Total | 431 | 1,349 | 1,311 | 38 | 0 |

Core each platform: 306 isolated serial, 26 isolated parallel, 37 reusable = 369. Official extensions 78 per platform; eight examples retained on Ubuntu. The 431 class executions match the baseline CSV in class name, test count, failures, errors and skipped count. No test case removed. The focused fork comparisons separately verified full testcase identifiers.

### Comparable full test phase timings (item 1.6 open)

Timed actual Surefire executions from their start log to aggregate results. Add the phases (serial, parallel, reusable) without double counting; the Build31 serial phase included all 332 non-reused cases. The total Maven desktop install includes compilation and packaging but not later extension/native checks.

| Platform | Build31 core Surefire | Candidate core Surefire | Build31 desktop install | Candidate desktop install |
| --- | ---: | ---: | ---: | ---: |
| Windows | 562.75 s | 724.38 s (+28.7%) | 9:55 | 12:48 |
| macOS | 793.39 s | 685.34 s (-13.6%) | 14:04 | 12:24 |
| Ubuntu | 637.24 s | 499.93 s (-21.5%) | 11:41 | 9:05 |

The Windows slowdown is concentrated outside the new parallel phase: StructuredLanguageServerTest 28.25 → 64.30 s, ProjectReloadTest 56.85 → 84.49 s, EditorTest 39.31 → 55.81 s and DebuggerTest 15.69 → 26.42 s. Those classes remain serial with unchanged assertions. Runner/cache and phase variation need investigation; do not claim a general speedup from one hosted run. Repeat comparable timing and distinguish release upload/setup overhead before closing item 1.6.

### Repeated Windows full validation (item 1.6)

[Run 53179288523, attempt 2](https://github.com/frame-dev/Frame-Editor/actions/runs/53179288523/attempts/2) passed again, with the full native Gates and no publication. Windows core Surefire 724.05 s serial + 79.12 s parallel + 15.14 s reused = 818.31 s; desktop install 14:31. The selected serial classes remain slower or variable: StructuredLanguageServerTest 33.23 s, ProjectReloadTest 98.24 s, EditorTest 60.92 s, DebuggerTest 30.94 s. To isolate source/config versus host/cache variance, a read-only Windows-only diagnostic runs the same four classes (36 cases, four conditional skips) on the same runner, pinned Build31 source versus current candidate, with two opposite orders and identical pinned toolchain setup. Separate compilation and homes; checks exact testcase identities and skips. No release or artifact publication. This is diagnostic evidence, not a full-release substitute. The workflow parse and synthetic report acceptance/missing-class rejection passed locally.

### Matched Windows runner timing investigation (item 1.6 complete)

[Windows same-runner serial timing](https://github.com/frame-dev/Frame-Editor/actions/runs/53186555959), both order jobs green. Each compared exactly 36 testcase identifiers with the same four conditional skips and zero failures/errors.

| Order | Build31 | Candidate | Second traversal |
| --- | ---: | ---: | --- |
| Candidate first | 146.38 s | 211.75 s | Build31 faster |
| Build31 first | 243.58 s | 220.34 s | Candidate faster |

The second traversal was faster on both hosts, irrespective of source revision; the measured source delta changes sign with ordering. ProjectReloadTest and DebuggerTest show particularly large order effects. The source diff between the published Build31 commit and the full-matrix candidate contains no changes in application Java/resources; the only Java test change adds phase timings to ProjectReloadTest, with all assertions retained. Effective scheduling differences are limited to the reviewed independent suites. These comparisons do not establish a Windows product regression or a reliable Windows full-suite speedup. The targeted 26-case parallel phase improved in both matched comparisons on all three platforms; macOS and Ubuntu full-suite phase times improved in the initial matrix, while Windows was slower in both full hosted attempts. Report this limitation without claiming universal improvement. Measurement and investigation are complete; the full suite remains required, and later optimizations must be evaluated with same-runner paired measurements and preserved coverage. No release was generated.

### Actual failure-path proof (item 1.7 complete)

On local Mac and [hosted Ubuntu 53188603234](https://github.com/frame-dev/Frame-Editor/actions/runs/53188603234), the same disposable-worktree probe rejected an unreviewed changed-area file (exit 2), inserted a real intentional Java assertion and verified that the actual smoke command rejected it (exit 1, recorded assertion marker in Surefire report), then restored the source and passed the original 14 Java cases. The release metadata (10), abandoned-draft cleanup (2), sanitized summary (4) and scheduling (3) policies passed on both platforms, including missing required asset/digest/license, missing/failed reports, and malformed scheduling coverage. Original source is restored and scratch fixture removed; no fault is committed. The full 1,349-case native matrix separately passed with exact class counts and conditional skips. The read-only branch workflows cannot publish and the full validation-only jobs explicitly skipped preparation and publication. Real release packaging/checks remain mandatory, with publication reserved for main and separate approval. Section 1 is complete.
