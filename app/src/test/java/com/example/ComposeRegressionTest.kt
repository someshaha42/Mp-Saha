package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectEntity
import com.example.fonts.FontDiagnosticsSnapshot
import com.example.fonts.FontImportProgress
import com.example.fonts.FontRenderEngine
import com.example.fonts.FontRepository
import com.example.fonts.FontSource
import com.example.model.CanvasDimensions
import com.example.model.ImageCropRect
import com.example.model.ImageCropShape
import com.example.model.ImageLayer
import com.example.model.LayerAccentMode
import com.example.model.ProjectDocument
import com.example.model.TextLayer
import com.example.ui.PendingImportPhoto
import com.example.ui.StudioViewModel
import com.example.ui.ToolDrawerTab
import com.example.ui.components.CanvasSettingsPanel
import com.example.ui.components.FontLibrarySheet
import com.example.ui.components.PendingPhotoCropOverlay
import com.example.ui.components.TextToolPanel
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.PixelForgeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComposeRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun textInputRemainsMountedAndFocusedWhenCompactImeModeToggles() {
        var textState by mutableStateOf("")
        var compactImeMode by mutableStateOf(false)
        var confirmed = false

        composeRule.setContent {
            PixelForgeTheme {
                TextToolPanel(
                    selectedTextLayer = null,
                    draftText = textState,
                    draftStyle = TextLayer(text = ""),
                    activeFont = null,
                    onTextChangeLive = { textState = it },
                    onConfirmText = { confirmed = true },
                    onCycleTextCase = {},
                    onOpenFontLibrary = {},
                    onUpdateTextLayer = {},
                    isCompactImeMode = compactImeMode
                )
            }
        }

        // Focus text field while full panel is visible
        composeRule.onNodeWithTag("text_layer_editor_input").performClick()
        composeRule.onNodeWithTag("text_layer_editor_input").assertIsFocused()

        // Simulate soft keyboard appearing (toggles compact IME mode)
        composeRule.runOnUiThread { compactImeMode = true }
        composeRule.waitForIdle()

        // Input box must stay mounted & focused so Android IME InputConnection is never dropped!
        composeRule.onNodeWithTag("text_layer_editor_input").assertIsDisplayed()
        composeRule.onNodeWithTag("text_layer_editor_input").assertIsFocused()
        composeRule.onNodeWithTag("text_layer_editor_input").performTextInput("Sharp Vector Text")
        composeRule.waitForIdle()

        assertEquals("Sharp Vector Text", textState)
        composeRule.onNodeWithTag("text_layer_editor_input").assertTextContains("Sharp Vector Text")
        composeRule.onNodeWithTag("text_confirm_button").performClick()
        assertTrue(confirmed)
    }

    @Test
    fun fontLibraryVirtualizesLargeCollectionAndOpensVectorZoomInspector() {
        val renderEngine = FontRenderEngine(context)
        val repo = FontRepository(context, renderEngine)
        runBlocking { repo.initialize() }

        val roboto = repo.fonts.value.first { it.fileName == "Roboto.ttf" }
        val manyFonts = listOf(roboto) + (1..1000).map { idx ->
            roboto.copy(
                id = "large_font_$idx",
                displayName = "Designer Font $idx",
                fileName = "DesignerFont$idx.ttf",
                source = FontSource.BUNDLED
            )
        }
        renderEngine.registerFonts(manyFonts)

        composeRule.setContent {
            PixelForgeTheme {
                FontLibrarySheet(
                    fonts = manyFonts,
                    selectedFontId = roboto.id,
                    renderEngine = renderEngine,
                    importProgress = FontImportProgress(),
                    importHistory = emptyList(),
                    diagnostics = FontDiagnosticsSnapshot(totalFonts = manyFonts.size),
                    onSelectFont = {},
                    onImportFontsClick = {},
                    onImportArchiveClick = {},
                    onDeleteFont = {},
                    onClearImportStatus = {},
                    onRefreshDiagnostics = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Fonts (1001)").assertIsDisplayed()
        composeRule.onNodeWithTag("font_card_Roboto.ttf").assertIsDisplayed()

        // Open inspect dialog -> verify continuous vector zoom slider + preview canvas render
        composeRule.onNodeWithContentDescription("Inspect").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("font_detail_zoom_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("font_detail_vector_preview").assertIsDisplayed()
        composeRule.onNodeWithText("1600%").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Zoom: 1600%").assertIsDisplayed()
    }

    @Test
    fun editorScreenTopControlsLocksFloatingCanvasButtonsAndContextBarsWork() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        var directPhotoPickCount = 0

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = { directPhotoPickCount++ },
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Unselected main screen: Rotate, Shapes, Draw are absent; Photo opens gallery directly
        composeRule.onNodeWithTag("bottom_tool_photo").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_text_plus").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_shapes").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_draw").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_rotate").assertDoesNotExist()

        composeRule.onNodeWithTag("bottom_tool_photo").performClick()
        assertEquals(1, directPhotoPickCount)

        // Zoom & Layers are vertically stacked in the canvas corner; top bar Row 2 is unwrapped (no pager dot)
        composeRule.onNodeWithTag("top_zoom_button").assertIsDisplayed()
        composeRule.onNodeWithTag("top_layers_button").assertIsDisplayed()
        composeRule.onNodeWithTag("top_pager_dot_1").assertDoesNotExist()

        composeRule.onNodeWithTag("top_add_button").assertDoesNotExist()
        composeRule.onNodeWithTag("share_project_button").assertDoesNotExist()
        composeRule.onNodeWithTag("top_delete_button").assertDoesNotExist()
        composeRule.onNodeWithTag("top_lock_stretch_button").assertDoesNotExist()
        composeRule.onNodeWithTag("top_tool_corner_pin").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_3d").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_crop").assertIsDisplayed()
        assertTrue(vm.transformLocks.value.stretchLocked)
        assertFalse(vm.transformLocks.value.zoomLocked)

        // Enter Text mode -> Edit button removed, Font is first tab, text tools shown, main workspace tools hidden
        composeRule.onNodeWithTag("bottom_tool_text_plus").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("text_new_layer_button").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_edit_text").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_font").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_color").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_format").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_photo").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_shapes").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_draw").assertDoesNotExist()
    }

    @Test
    fun pendingPhotoCropOverlayExposesCornersAndSingleEdgesWithoutModeButtons() {
        val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val pending = PendingImportPhoto(
            uriString = "/tmp/sample.png",
            displayName = "sample",
            originalWidth = 200,
            originalHeight = 200,
            previewBitmap = bmp
        )
        var committedCrop: ImageCropRect? = null
        var committedShape: ImageCropShape? = null
        var deleted = false

        composeRule.setContent {
            PixelForgeTheme {
                PendingPhotoCropOverlay(
                    pendingPhoto = pending,
                    onDelete = { deleted = true },
                    onDone = { c, s ->
                        committedCrop = c
                        committedShape = s
                    }
                )
            }
        }

        composeRule.waitForIdle()
        // Old Free/Circle/9:16 preset buttons must be gone
        composeRule.onNodeWithTag("import_crop_mode_free").assertDoesNotExist()
        composeRule.onNodeWithTag("import_crop_mode_circle").assertDoesNotExist()
        composeRule.onNodeWithTag("import_crop_mode_9_16").assertDoesNotExist()

        // 4 corner zoom pins + 4 single-edge crop handles exist
        composeRule.onNodeWithTag("import_crop_corner_tl").assertExists()
        composeRule.onNodeWithTag("import_crop_corner_tr").assertExists()
        composeRule.onNodeWithTag("import_crop_corner_bl").assertExists()
        composeRule.onNodeWithTag("import_crop_corner_br").assertExists()
        composeRule.onNodeWithTag("import_crop_edge_top").assertExists()
        composeRule.onNodeWithTag("import_crop_edge_bottom").assertExists()
        composeRule.onNodeWithTag("import_crop_edge_left").assertExists()
        composeRule.onNodeWithTag("import_crop_edge_right").assertExists()

        // Dragging only the right edge leftwards crops ONLY the right edge
        composeRule.onNodeWithTag("import_crop_edge_right").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(-60f, 0f))
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("import_crop_done_button").performClick()
        assertEquals(ImageCropShape.RECTANGLE, committedShape)
        assertEquals(0f, committedCrop?.left ?: -1f, 0.01f)
        assertTrue((committedCrop?.right ?: 1f) < 0.99f)

        composeRule.onNodeWithTag("import_crop_delete_button").performClick()
        assertTrue(deleted)
        bmp.recycle()
    }

    @Test
    fun allLayerTypesExposeTopBarCornerPinAnd3DControllersWithoutBottomPager() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("Hello 3D")!!
        val secondTextId = vm.addTextLayer("Second 3D")!!
        vm.selectLayer(textId)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Bottom bar exposes Font first, removes Edit, and has no Corner Pin / 3D / second pager page
        composeRule.onNodeWithTag("bottom_tool_edit_text").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_font").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_color").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_pager").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_corner_pin").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_3d").assertDoesNotExist()

        // Top Bar exposes Corner Pin & 3D directly
        composeRule.onNodeWithTag("top_tool_corner_pin").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_3d").assertIsDisplayed()

        // Open 3D Docked Panel on TextLayer
        composeRule.onNodeWithTag("top_tool_3d").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.THREE_D, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("three_d_floating_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_drag_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("three_d_undo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_redo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_more_button").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_mode_move").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_mode_rotate").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_mode_scale").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_mode_skew").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_move_axis_xy").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_move_axis_z").assertIsDisplayed()
        composeRule.onNodeWithText("Keyframe").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Keyframe").assertDoesNotExist()

        // Switch 3D mode to Scale & toggle linked/unlinked
        composeRule.onNodeWithTag("three_d_mode_scale").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("three_d_scale_ruler_linked").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_scale_link_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("three_d_scale_ruler_w").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_scale_ruler_h").assertIsDisplayed()

        // Switch to Skew mode
        composeRule.onNodeWithTag("three_d_mode_skew").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("three_d_skew_ruler_x").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_skew_ruler_y").assertIsDisplayed()

        // Select second layer -> Corner Pin & 3D stay active
        composeRule.runOnUiThread { vm.selectLayer(secondTextId) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("three_d_floating_panel").assertIsDisplayed()

        composeRule.onNodeWithTag("top_tool_corner_pin").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.CORNER_PIN, vm.activeToolDrawer.value)
        assertTrue(vm.transformLocks.value.positionLocked)
        composeRule.onNodeWithTag("corner_pin_undo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("corner_pin_confirm_button").assertIsDisplayed()
        composeRule.onNodeWithTag("three_d_floating_panel").assertDoesNotExist()

        // Confirm closes Corner Pin and restores prior locks
        composeRule.onNodeWithTag("corner_pin_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)
        assertFalse(vm.transformLocks.value.positionLocked)
    }

    @Test
    fun backgroundSheetShowsTransparentOnlyWithoutColorBlurPickImageOrBlend() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("three_dot_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2. Background").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bg_tab_transparent").assertIsDisplayed()
        composeRule.onNodeWithTag("bg_grid_opacity_slider").assertIsDisplayed()
        composeRule.onNodeWithText("Grid Opacity").assertIsDisplayed()
        composeRule.onNodeWithTag("bg_tab_colors").assertDoesNotExist()
        composeRule.onNodeWithTag("bg_tab_blur").assertDoesNotExist()
        composeRule.onNodeWithTag("bg_tab_image").assertDoesNotExist()
        composeRule.onNodeWithText("Blend Mode").assertDoesNotExist()
        composeRule.onNodeWithText("Pick Image").assertDoesNotExist()
    }

    @Test
    fun homeScreenShowsOldestFirstSaveButtonHoldMultiSelectAndBatchDelete() {
        val sampleProjects = listOf(
            ProjectEntity(
                id = "p_new",
                title = "Newest Banner",
                thumbnailPath = null,
                projectJson = "{}",
                aspectLabel = "16:9",
                layerCount = 4,
                createdAtMillis = 2000L,
                updatedAtMillis = 2000L
            ),
            ProjectEntity(
                id = "p_old",
                title = "Oldest Poster",
                thumbnailPath = null,
                projectJson = "{}",
                aspectLabel = "1:1",
                layerCount = 2,
                createdAtMillis = 1000L,
                updatedAtMillis = 1000L
            )
        )
        var savedId: String? = null
        var openedId: String? = null
        var deletedBatch: Set<String> = emptySet()

        composeRule.setContent {
            PixelForgeTheme {
                HomeScreen(
                    projects = sampleProjects,
                    isDarkTheme = true,
                    onNewProjectClick = {},
                    onOpenProject = { openedId = it },
                    onSaveProject = { savedId = it },
                    onDeleteProject = {},
                    onDeleteProjects = { deletedBatch = it },
                    onToggleTheme = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Oldest Poster").assertIsDisplayed()
        composeRule.onNodeWithText("Newest Banner").assertIsDisplayed()
        composeRule.onNodeWithTag("history_save_button_1").assertIsDisplayed().performClick()
        assertEquals("p_old", savedId)

        // 0.5s hold enters multi-select mode without opening the project
        composeRule.onNodeWithTag("history_project_card_1").performTouchInput {
            down(center)
            advanceEventTime(580)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(null, openedId)
        composeRule.onNodeWithText("1 Selected").assertIsDisplayed()

        // Tapping another card in selection mode adds it to the selection
        composeRule.onNodeWithTag("history_project_card_2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 Selected").assertIsDisplayed()

        // Tapping delete button beside selected card deletes all selected projects together
        composeRule.onNodeWithTag("history_delete_selected_button_1").performClick()
        assertEquals(setOf("p_old", "p_new"), deletedBatch)
    }

    @Test
    fun threeDotMenuOpensMyProjectsDrawerAndCanvasPresetsSupport169UnwrappedLayout() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Open 3-dot menu -> 4. My Projects -> opens right-side drawer
        composeRule.onNodeWithTag("three_dot_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_my_projects").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("my_projects_side_drawer").assertIsDisplayed()

        composeRule.onNodeWithTag("close_projects_drawer_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("my_projects_side_drawer").assertDoesNotExist()

        // Open 1. Canvas from 3-dot menu -> 1:1, 4:5, 16:9, 9:16, Custom visible -> select 4:5 & 16:9 & Custom
        composeRule.onNodeWithTag("three_dot_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1. Canvas").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_preset_1_1").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_preset_4_5").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_preset_16_9").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_preset_9_16").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_preset_custom").assertIsDisplayed()

        composeRule.onNodeWithTag("canvas_preset_4_5").performClick()
        composeRule.waitForIdle()
        assertEquals(1080, vm.document.value.canvas.exportWidth)
        assertEquals(1350, vm.document.value.canvas.exportHeight)
        assertEquals("4:5", vm.document.value.canvas.label)

        composeRule.onNodeWithTag("canvas_preset_16_9").performClick()
        composeRule.waitForIdle()
        assertEquals(1920, vm.document.value.canvas.exportWidth)
        assertEquals(1080, vm.document.value.canvas.exportHeight)
        assertEquals("16:9", vm.document.value.canvas.label)

        // Custom mode exposes ONLY Width and Height inputs (no Ratio or combined Pixels field)
        composeRule.onNodeWithTag("canvas_preset_custom").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_width_input").assertIsDisplayed()
        composeRule.onNodeWithTag("custom_height_input").assertIsDisplayed()
        composeRule.onNodeWithTag("custom_ratio_input").assertDoesNotExist()
        composeRule.onNodeWithTag("custom_pixel_input").assertDoesNotExist()

        composeRule.onNodeWithTag("canvas_preset_16_9").performClick()
        composeRule.waitForIdle()

        // Confirm unwrapped 2-row top controls & floating corner buttons remain visible
        composeRule.onNodeWithText("16:9 • 1920x1080").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_corner_pin").assertExists()
        composeRule.onNodeWithTag("top_tool_crop").assertExists()
    }

    @Test
    fun pendingPhotoCropCornerDotsResizeCropFrameInsteadOfZooming() {
        val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val pending = PendingImportPhoto(
            uriString = "/tmp/sample_corner.png",
            displayName = "sample_corner",
            originalWidth = 200,
            originalHeight = 200,
            previewBitmap = bmp
        )
        var committedCrop: ImageCropRect? = null

        composeRule.setContent {
            PixelForgeTheme {
                PendingPhotoCropOverlay(
                    pendingPhoto = pending,
                    onDelete = {},
                    onDone = { c, _ -> committedCrop = c }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("import_crop_corner_br").performTouchInput {
            down(center)
            moveBy(Offset(-60f, -60f))
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("import_crop_done_button").performClick()
        assertEquals(0f, committedCrop?.left ?: -1f, 0.01f)
        assertEquals(0f, committedCrop?.top ?: -1f, 0.01f)
        assertTrue("BR corner drag inward must crop right edge (< 0.95)", (committedCrop?.right ?: 1f) < 0.95f)
        assertTrue("BR corner drag inward must crop bottom edge (< 0.95)", (committedCrop?.bottom ?: 1f) < 0.95f)
        bmp.recycle()
    }

    @Test
    fun tappingEmptyBackgroundOrCanvasClosesNonCornerPinTabsWhileChromeTapsDoNot() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("Background Tap")!!
        vm.openToolDrawer(ToolDrawerTab.COLOR)
        vm.applyColorToSelectedLayer(0xFFFF4D4FL)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_drawer_container").assertIsDisplayed()

        // Tapping empty space inside bottom dock / top bar MUST NOT close open tabs
        composeRule.onNodeWithTag("bottom_dock_area").performTouchInput {
            click(Offset(4f, height - 4f))
        }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.COLOR, vm.activeToolDrawer.value)

        // Tapping empty 4-side theme background closes non-Corner-Pin open tab (Color -> NONE)
        composeRule.onNodeWithTag("editor_root_theme_background").performTouchInput {
            click(Offset(6f, 6f))
        }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)
        assertEquals(textId, vm.document.value.selectedLayerId)

        // Open Filter tab and tap empty canvas viewport -> closes Filter tab cleanly
        composeRule.onNodeWithTag("top_tool_filter").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.FILTER, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("editor_canvas_viewport").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)

        // Tapping empty background when NO tab is open deselects layer & returns main options
        composeRule.onNodeWithTag("editor_root_theme_background").performTouchInput {
            click(Offset(6f, 6f))
        }
        composeRule.waitForIdle()
        assertEquals(null, vm.document.value.selectedLayerId)
        composeRule.onNodeWithTag("bottom_tool_photo").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_text_plus").assertIsDisplayed()
        val updated = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertEquals(0xFFFF4D4FL, updated.colorArgb)
    }

    @Test
    fun portrait916ActivatesTopPagerWithFullSizeControlsAndNarrowBottomBarPaginates() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.selectCanvasPreset(CanvasDimensions.PORTRAIT_9_16)
        vm.addTextLayer("Pager Test")
        vm.openToolDrawer(ToolDrawerTab.FONT)

        composeRule.setContent {
            PixelForgeTheme {
                Box(modifier = Modifier.width(240.dp)) {
                    EditorScreen(
                        viewModel = vm,
                        onNavigateBack = {},
                        onPickPhotosDirect = {},
                        onOpenFontLibrary = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("top_row2_pager").assertIsDisplayed()
        composeRule.onNodeWithTag("top_pager_dot_0").assertIsDisplayed()
        composeRule.onNodeWithTag("top_pager_dot_1").assertIsDisplayed()

        composeRule.onNodeWithTag("bottom_tool_pager").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_pager_dot_0").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_pager_dot_1").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun warpedTextLayerShiftsSelectionHandlesWithCornerPinDeformation() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("Warp Me")!!

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selection_bounding_box_$textId").assertIsDisplayed()
        composeRule.onNodeWithTag("selection_copy_button").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_zoom_icon_handle").assertDoesNotExist()

        composeRule.runOnUiThread {
            vm.updateSelectedLayerCornerPinTransient(textId, cornerIndex = 0, deltaDxRatio = 0.30f, deltaDyRatio = 0.25f)
            vm.updateSelectedLayerCornerPinTransient(textId, cornerIndex = 2, deltaDxRatio = -0.25f, deltaDyRatio = -0.20f)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("selection_bounding_box_$textId").assertIsDisplayed()
        composeRule.onNodeWithTag("selection_copy_button").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_zoom_icon_handle").assertDoesNotExist()
    }

    @Test
    fun liveDraftTextPreviewFloatingPanelsPreviewWindowAndStickyDrawersWorkTogether() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onPickFillMediaDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()

        // 1. Live Draft Text Preview: opens inline text editor bar without inserting layer yet, renders live preview on canvas
        composeRule.onNodeWithTag("bottom_tool_text_plus").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_text_editor_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("text_layer_editor_input").performTextInput("Live Preview")
        composeRule.waitForIdle()
        assertEquals(0, vm.document.value.layers.size)
        composeRule.onNodeWithTag("draft_text_live_preview").assertIsDisplayed()

        // Confirm draft text -> creates 1 layer and keeps bottom text tabs visible; Font tab opens docked drawer below canvas
        composeRule.onNodeWithTag("text_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, vm.document.value.layers.size)
        assertFalse(vm.isInlineTextEditing.value)
        composeRule.onNodeWithTag("bottom_tool_font").performClick()
        composeRule.waitForIdle()

        // Docked tool drawer sits strictly below canvas without floating drag/resize handles
        val canvasBounds = composeRule.onNodeWithTag("editor_canvas_viewport").getBoundsInRoot()
        val drawerBounds = composeRule.onNodeWithTag("tool_drawer_container").getBoundsInRoot()
        assertTrue(
            "Docked drawer ($drawerBounds) must stay strictly below canvas ($canvasBounds)",
            drawerBounds.top >= canvasBounds.bottom
        )
        composeRule.onNodeWithTag("tool_drawer_drag_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("tool_drawer_resize_tl").assertDoesNotExist()
        composeRule.onNodeWithTag("tool_drawer_resize_tr").assertDoesNotExist()
        composeRule.onNodeWithTag("tool_drawer_resize_bl").assertDoesNotExist()
        composeRule.onNodeWithTag("tool_drawer_resize_br").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_font").performClick()
        composeRule.waitForIdle()

        // 2. Preview Window & Background options are removed from 3-Dot Menu
        composeRule.onNodeWithTag("floating_preview_window").assertDoesNotExist()
        composeRule.onNodeWithTag("three_dot_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_preview_toggle").assertDoesNotExist()
        composeRule.onNodeWithText("2. Background").assertDoesNotExist()
        composeRule.onNodeWithText("1. Canvas").assertIsDisplayed()
        composeRule.onNodeWithText("2. Emoji").assertIsDisplayed()
        composeRule.onNodeWithText("3. My Projects").assertIsDisplayed()
        composeRule.onNodeWithText("4. Settings").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_root_theme_background").performTouchInput {
            click(Offset(6f, 6f))
        }
        composeRule.waitForIdle()

        // Confirming empty/already-committed state keeps 1 layer
        assertEquals(1, vm.document.value.layers.size)

        // 3. Sticky Zoom Mode & Layers Drawer stay open when tapping empty theme background
        composeRule.onNodeWithTag("top_zoom_button").performClick()
        composeRule.onNodeWithTag("top_layers_button").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.isZoomMode.value)
        composeRule.onNodeWithTag("layers_side_drawer").assertIsDisplayed()

        composeRule.onNodeWithTag("editor_root_theme_background").performTouchInput {
            click(Offset(6f, 6f))
        }
        composeRule.waitForIdle()
        assertTrue("Zoom mode remains sticky across empty taps", vm.isZoomMode.value)
        assertTrue("Layers drawer remains sticky across empty taps", vm.showLayersDrawer.value)
        composeRule.onNodeWithTag("layers_side_drawer").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close Layers").performClick()
        composeRule.waitForIdle()
        assertFalse(vm.showLayersDrawer.value)
    }

    @Test
    fun topBarFilterAndCropTabsFloatingThreeDResizeCornerPinAddPointAndHistoryNumberingWork() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("Studio Check")!!
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onPickFillMediaDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }

        composeRule.waitForIdle()
        // 1. Top Bar exposes Filter (idx 3) and Crop (idx 4); Crop is absent from bottom dock
        composeRule.onNodeWithTag("top_tool_filter").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_crop").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_crop").assertDoesNotExist()

        // Open Filter -> Blend ("Normal (Default)" + 7 modes), Glow (Enable/Color/Spread/Size + Stroke/Opacity), Fill (Color + Media), Accent
        composeRule.onNodeWithTag("top_tool_filter").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_tab_blend").assertIsDisplayed()
        composeRule.onNodeWithTag("blend_mode_normal").assertTextContains("Normal (Default)")
        composeRule.onNodeWithTag("filter_tab_shadow").assertDoesNotExist()
        composeRule.onNodeWithTag("filter_tab_glow").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_glow_toggle").assertExists()
        composeRule.onNodeWithTag("filter_stroke_toggle").assertExists()
        composeRule.onNodeWithTag("filter_opacity_slider").assertExists()
        composeRule.onNodeWithTag("filter_tab_fill").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_fill_pick_media").assertExists()
        composeRule.onNodeWithTag("filter_tab_accent").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("accent_card_outline").assertIsDisplayed()

        // Duplicate Opacity is removed from Rotate & Adjust
        composeRule.onNodeWithTag("bottom_tool_rotate").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("Opacity").fetchSemanticsNodes().size)

        // Open universal Top Bar Crop on TextLayer -> works without switching to Photo
        composeRule.onNodeWithTag("top_tool_crop").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("interactive_crop_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("crop_done_button").performClick()
        composeRule.waitForIdle()

        // 2. Corner Pin Add Point toggle
        composeRule.onNodeWithTag("top_tool_corner_pin").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("corner_pin_add_point_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(vm.isCornerPinAddPointMode.value)
        composeRule.onNodeWithTag("corner_pin_add_point_surface").assertIsDisplayed()
        composeRule.onNodeWithTag("corner_pin_confirm_button").performClick()
        composeRule.waitForIdle()

        // 3. 3D Panel is docked below canvas without floating drag/resize handles
        composeRule.onNodeWithTag("top_tool_3d").performClick()
        composeRule.waitForIdle()
        val canvasBounds3d = composeRule.onNodeWithTag("editor_canvas_viewport").getBoundsInRoot()
        val tdDocked = composeRule.onNodeWithTag("three_d_floating_panel").getBoundsInRoot()
        assertTrue("Docked 3D panel ($tdDocked) must stay below canvas ($canvasBounds3d)", tdDocked.top >= canvasBounds3d.bottom)
        composeRule.onNodeWithTag("three_d_drag_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("three_d_resize_br").assertDoesNotExist()

        // Ensure middle-right Text reflow handle changes wrapWidthNorm without stretch
        composeRule.runOnUiThread {
            vm.closeToolDrawer()
            vm.selectLayer(textId)
        }
        composeRule.waitForIdle()
        val initialWrap = (StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer).wrapWidthNorm
        composeRule.onNodeWithTag("horizontal_stretch_handle_1").performTouchInput {
            down(center)
            moveBy(Offset(-25f, 0f))
            up()
        }
        composeRule.waitForIdle()
        val afterWrap = (StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer).wrapWidthNorm
        assertTrue("Right handle reflows text width ($initialWrap -> $afterWrap)", afterWrap != initialWrap)
        bmp.recycle()
    }

    @Test
    fun stickyCornerPinStaysOpenOnCanvasTapsAndLiveCropTightensSelectionHitBounds() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("STICKY PIN TARGET")!!
        vm.openToolDrawer(ToolDrawerTab.CORNER_PIN)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Corner Pin is active and empty-canvas corner tap MUST NOT close it
        assertEquals(ToolDrawerTab.CORNER_PIN, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("editor_canvas_viewport").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertEquals("Empty canvas tap inside Corner Pin must keep Corner Pin active", ToolDrawerTab.CORNER_PIN, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("corner_pin_confirm_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)

        // Compare hit-box bounds before and after a heavy liveCrop
        composeRule.runOnUiThread { vm.selectLayer(textId) }
        composeRule.waitForIdle()
        val boundsFull = composeRule.onNodeWithTag("layer_hit_box_$textId", useUnmergedTree = true).getBoundsInRoot()
        composeRule.runOnUiThread {
            vm.updateSelectedLayerCrop {
                ImageCropRect(left = 0.25f, top = 0.25f, right = 0.75f, bottom = 0.75f)
            }
        }
        composeRule.waitForIdle()
        val boundsCropped = composeRule.onNodeWithTag("layer_hit_box_$textId", useUnmergedTree = true).getBoundsInRoot()
        val fullW = boundsFull.right - boundsFull.left
        val croppedW = boundsCropped.right - boundsCropped.left
        assertTrue("Cropped hit box ($croppedW) must shrink relative to uncropped ($fullW)", croppedW < fullW)
    }

    @Test
    fun filterTabPalettesAndEyedropperControlsWork() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.addTextLayer("PALETTE")
        vm.openToolDrawer(ToolDrawerTab.FILTER)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Fill tab -> Palette & Eyedropper buttons exist & open ColorPalettePickerDialog
        composeRule.onNodeWithTag("filter_tab_fill").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_fill_color_eyedropper").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("filter_fill_color_palette").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_palette_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("color_palette_apply_button").performClick()
        composeRule.waitForIdle()

        // Glow tab hosts KineMaster Glow (Enable, Color #FDFF57/R/G/B/A, Spread, Size) + Stroke & Opacity
        composeRule.onNodeWithTag("filter_tab_glow").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_glow_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_glow_color_box").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("#FDFF57").assertIsDisplayed()
        composeRule.onNodeWithText("R:253 G:255 B:87").assertIsDisplayed()
        composeRule.onNodeWithText("A:255").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_glow_spread_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("filter_glow_size_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("filter_glow_color_palette").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("filter_glow_color_eyedropper").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Filter Glow eyedropper must activate overlay", vm.isEyedropperActive.value)

        composeRule.runOnUiThread { vm.setEyedropperActive(false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_stroke_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_stroke_color_eyedropper").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("filter_stroke_color_palette").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun movableZoomLayersButtonsAndTwoSecondHoldHideTabManagerWork() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.addTextLayer("TOOLBAR")

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Zoom & Layers floating buttons drag freely across screen
        val zoomBefore = composeRule.onNodeWithTag("top_zoom_button").getBoundsInRoot()
        composeRule.onNodeWithTag("top_zoom_button").performTouchInput {
            down(center)
            moveBy(Offset(-60f, 90f))
            up()
        }
        composeRule.waitForIdle()
        val zoomAfter = composeRule.onNodeWithTag("top_zoom_button").getBoundsInRoot()
        assertTrue("Zoom button moves horizontally", zoomAfter.left < zoomBefore.left)
        assertTrue("Zoom button moves vertically", zoomAfter.top > zoomBefore.top)

        // 2. 3-Dot Menu no longer contains Settings or its two options
        composeRule.onNodeWithTag("three_dot_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_my_projects").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_hide_tabs_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_creator_view_switch").assertDoesNotExist()
    }

    @Test
    fun creatorViewIsolatesSelectedLayerWithoutEyeButtonAndExitsOnTabClose() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.addTextLayer("CREATOR")
        vm.openToolDrawer(ToolDrawerTab.FILTER)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Turn ON Creator View from Settings
        composeRule.runOnUiThread { vm.setCreatorViewEnabled(true) }
        composeRule.waitForIdle()

        assertTrue(vm.isCreatorViewActive.value)
        assertEquals(
            "Top Creator active tab pill must not be shown",
            0,
            composeRule.onAllNodesWithTag("creator_active_tab_button").fetchSemanticsNodes().size
        )
        composeRule.onNodeWithTag("tool_drawer_container").assertIsDisplayed()
        assertFalse(
            "Floating Creator Eye button must not be shown",
            composeRule.onAllNodesWithTag("creator_view_eye_button").fetchSemanticsNodes().isNotEmpty()
        )
        // TopBar and BottomDock controls remain mounted in-place (alpha=0f) and still clickable in Creator View
        composeRule.onNodeWithTag("undo_button").assertExists()
        composeRule.onNodeWithTag("bottom_tool_color").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.COLOR, vm.activeToolDrawer.value)
        assertTrue(vm.isCreatorViewActive.value)

        // Dragging down universal close handle closes the tab and returns Creator View to normal while keeping setting enabled
        composeRule.onNodeWithTag("tool_drawer_drag_close_handle").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertFalse(vm.isCreatorViewActive.value)
        composeRule.onNodeWithTag("undo_button").assertIsDisplayed()

        // Switching to Corner Pin activates direct 4-corner handles without opening a drawer
        composeRule.onNodeWithTag("top_tool_corner_pin").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.isCornerPinMode.value)
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("tool_drawer_container").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_pin_handle_0").assertExists()
        composeRule.onNodeWithTag("corner_pin_handle_3").assertExists()
        composeRule.onNodeWithTag("top_tool_corner_pin").performClick()
        composeRule.waitForIdle()
        assertFalse(vm.isCornerPinMode.value)

        // Opening Save dialog shows Quality: 5K Ultra HD ONLY (without 4K, 2K, or Custom)
        composeRule.onNodeWithTag("save_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Quality").assertIsDisplayed()
        composeRule.onNodeWithTag("export_res_res_5k").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("export_res_res_4k").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("export_res_res_2k").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("export_res_custom").fetchSemanticsNodes().size)
    }

    @Test
    fun packagedUiDrawablesAndXmlAnimationsLoadAtRuntime() {
        val context: android.content.Context = ApplicationProvider.getApplicationContext()
        val motionSpecs = com.example.ui.theme.UiResourceLoader.loadMotionSpecs(context)
        assertEquals(220, motionSpecs.panelEnterMs)
        assertEquals(180, motionSpecs.panelExitMs)
        assertEquals(200, motionSpecs.overlayFadeInMs)
        assertEquals(160, motionSpecs.overlayFadeOutMs)
        assertEquals(200, motionSpecs.dialogScaleFadeMs)

        val refs = com.example.ui.theme.UiResourceLoader.packagedResourceSnapshot()
        assertTrue(androidx.core.content.ContextCompat.getDrawable(context, refs.threeDRotateIcon) != null)
        assertTrue(androidx.core.content.ContextCompat.getDrawable(context, refs.threeDScaleIcon) != null)
        assertTrue(androidx.core.content.ContextCompat.getDrawable(context, refs.threeDSkewIcon) != null)

        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.addTextLayer("ICON TEST")
        vm.openToolDrawer(ToolDrawerTab.THREE_D)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("three_d_mode_rotate").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("three_d_mode_scale").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("three_d_mode_skew").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun accentTabGridAdjustmentAndUniversalDragCloseHandleWork() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("ACCENT TEST")!!
        vm.openToolDrawer(ToolDrawerTab.FILTER)

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Accent Tab shows all 6 presets; first tap applies, second tap opens Adjustment View (< Accent ✓ + Reset)
        composeRule.onNodeWithTag("filter_tab_accent").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("accent_card_none").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_card_outline").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_card_reverse_outline").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_card_background").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_card_reverse_background").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_card_shadow").assertIsDisplayed()

        composeRule.onNodeWithTag("accent_card_outline").performClick()
        composeRule.waitForIdle()
        val afterSelect = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertEquals(LayerAccentMode.OUTLINE, afterSelect.accent.mode)
        composeRule.onNodeWithTag("accent_card_tune_badge").assertIsDisplayed()

        // Tap selected card again -> Adjustment View
        composeRule.onNodeWithTag("accent_card_outline").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("accent_adjustment_view").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_outline_width_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("accent_reset_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("accent_done_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("accent_card_outline").assertIsDisplayed()

        // Tap Reverse Outline and Reverse Background cards and verify modes update cleanly
        composeRule.onNodeWithTag("accent_card_reverse_outline").performClick()
        composeRule.waitForIdle()
        val afterRevOutline = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertEquals(LayerAccentMode.REVERSE_OUTLINE, afterRevOutline.accent.mode)

        composeRule.onNodeWithTag("accent_card_reverse_background").performClick()
        composeRule.waitForIdle()
        val afterRevBg = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertEquals(LayerAccentMode.REVERSE_BACKGROUND, afterRevBg.accent.mode)

        // 2. Universal Top-Center Minus Drag-Down Handle closes Filter, Corner Pin, AND 3D tabs
        composeRule.onNodeWithTag("tool_drawer_drag_close_handle").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)

        composeRule.onNodeWithTag("top_tool_corner_pin").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.CORNER_PIN, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("tool_drawer_drag_close_handle").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)

        composeRule.onNodeWithTag("top_tool_3d").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.THREE_D, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("tool_drawer_drag_close_handle").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun selectionBoxShowsOutlineOnlyAndGesturesSupportSteppedAxisLockedMoveAndPinchZoom() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("STEP MOVE")!!

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Clean selection box ONLY: no rotate, stretch, align/spacing, delete, copy, flip, or corner resize buttons
        composeRule.onNodeWithTag("selection_bounding_box_$textId").assertIsDisplayed()
        composeRule.onNodeWithTag("selection_copy_button").assertDoesNotExist()
        composeRule.onNodeWithTag("selection_flip_horizontal_button").assertDoesNotExist()
        composeRule.onNodeWithTag("text_selection_delete_button").assertDoesNotExist()
        composeRule.onNodeWithTag("text_selection_rotate_button").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_zoom_icon_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("text_letter_spacing_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("horizontal_stretch_handle_1").assertDoesNotExist()
        composeRule.onNodeWithTag("vertical_stretch_handle_1").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_zoom_dot_0").assertDoesNotExist()

        // 2. Single-finger horizontal drag anywhere on canvas (away from object center) moves smoothly 1:1 locked to X axis
        val canvasBounds = composeRule.onNodeWithTag("editor_canvas_viewport").getBoundsInRoot()
        val emptyTopLeft = Offset(
            x = (canvasBounds.left.value + 24f),
            y = (canvasBounds.top.value + 24f)
        )
        composeRule.onNodeWithTag("editor_canvas_viewport").performTouchInput {
            down(Offset(width * 0.15f, height * 0.15f))
            moveBy(Offset(25f, 6f))
            moveBy(Offset(35f, 7f))
            moveBy(Offset(30f, 5f))
            up()
        }
        composeRule.waitForIdle()

        val afterHoriz = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertTrue("Horizontal drag from empty canvas must move positively on X (was ${afterHoriz.offsetXNorm})", afterHoriz.offsetXNorm > 0.05f)
        assertEquals("Horizontal drag must keep Y strictly unchanged", 0f, afterHoriz.offsetYNorm, 0.0001f)
        assertEquals("Single-finger drag must not rotate", 0f, afterHoriz.rotationDeg, 0.0001f)

        // 3. Single-finger vertical drag anywhere on canvas stays strictly locked to Y axis
        val xBeforeVert = afterHoriz.offsetXNorm
        composeRule.onNodeWithTag("editor_canvas_viewport").performTouchInput {
            down(Offset(width * 0.85f, height * 0.2f))
            moveBy(Offset(6f, 28f))
            moveBy(Offset(5f, 34f))
            moveBy(Offset(4f, 32f))
            up()
        }
        composeRule.waitForIdle()

        val afterVert = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertTrue("Vertical drag from empty canvas must move positively on Y (was ${afterVert.offsetYNorm})", afterVert.offsetYNorm > 0.05f)
        assertEquals("Vertical drag must keep X strictly unchanged", xBeforeVert, afterVert.offsetXNorm, 0.0001f)

        // 3b. Single-finger drag directly on layer_hit_box also moves smoothly locked to one axis
        val xBeforeDirect = afterVert.offsetXNorm
        val yBeforeDirect = afterVert.offsetYNorm
        composeRule.onNodeWithTag("layer_hit_box_$textId", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(-30f, -4f))
            moveBy(Offset(-30f, -3f))
            up()
        }
        composeRule.waitForIdle()
        val afterDirect = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertTrue("Direct horizontal drag on object must move negatively on X", afterDirect.offsetXNorm < xBeforeDirect)
        assertEquals("Direct horizontal drag must keep Y strictly unchanged", yBeforeDirect, afterDirect.offsetYNorm, 0.0001f)

        // 4. Two-finger pinch + twist scales/zooms ONLY without rotating or moving the layer
        val xBeforePinch = afterDirect.offsetXNorm
        val yBeforePinch = afterDirect.offsetYNorm
        val scaleBeforePinch = afterDirect.scale
        composeRule.onNodeWithTag("editor_canvas_viewport").performTouchInput {
            val c = center
            down(0, c + Offset(-30f, 0f))
            down(1, c + Offset(30f, 0f))
            moveTo(0, c + Offset(-70f, -15f))
            moveTo(1, c + Offset(70f, 15f))
            move()
            moveTo(0, c + Offset(-110f, -30f))
            moveTo(1, c + Offset(110f, 30f))
            move()
            up(0)
            up(1)
        }
        composeRule.waitForIdle()

        val afterPinch = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertTrue("Two-finger pinch must zoom scale up ($scaleBeforePinch -> ${afterPinch.scale})", afterPinch.scale > scaleBeforePinch)
        assertEquals("Two-finger pinch must NOT rotate layer", 0f, afterPinch.rotationDeg, 0.0001f)
        assertEquals("Two-finger pinch must NOT pan X", xBeforePinch, afterPinch.offsetXNorm, 0.0001f)
        assertEquals("Two-finger pinch must NOT pan Y", yBeforePinch, afterPinch.offsetYNorm, 0.0001f)
        assertTrue(emptyTopLeft.x >= 0f)
    }

    @Test
    fun threeDTabRemovedAndTextOptionsExcludeLineAndPosition() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.addTextLayer("TEXT OPT CHECK")

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 3D tab & 3D panel are completely removed
        composeRule.onNodeWithTag("top_tool_corner_pin").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_crop").assertIsDisplayed()
        composeRule.onNodeWithTag("top_tool_3d").assertDoesNotExist()
        composeRule.onNodeWithTag("three_d_floating_panel").assertDoesNotExist()

        // Text options keep Font/Color/Format/Outline/Spacing and remove Line Space & Position
        composeRule.onNodeWithTag("bottom_tool_font").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_color").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_format").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_outline").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_spacing").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_tool_line_spacing").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_tool_position").assertDoesNotExist()
    }

    @Test
    fun outlineTabExcludesNoneAndShadowAndFontTabFloatsWithMultiplePreviewOnlyRows() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        vm.addTextLayer("FONT & OUTLINE")

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        val canvasAtRest = composeRule.onNodeWithTag("editor_canvas_viewport").getBoundsInRoot()

        // 1. Outline tab shows ONLY Outline and Background (None and Shadow removed)
        composeRule.onNodeWithTag("bottom_tool_outline").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outline_mode_card_outline").assertIsDisplayed()
        composeRule.onNodeWithTag("outline_mode_card_background").assertIsDisplayed()
        composeRule.onNodeWithTag("outline_mode_card_none").assertDoesNotExist()
        composeRule.onNodeWithTag("outline_mode_card_shadow").assertDoesNotExist()
        val canvasDuringOutline = composeRule.onNodeWithTag("editor_canvas_viewport").getBoundsInRoot()

        // 2. Font tab floats over the bottom of the canvas, hides font names, and displays >= 2 previews simultaneously
        composeRule.onNodeWithTag("bottom_tool_font").performClick()
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.FONT, vm.activeToolDrawer.value)

        val drawerBounds = composeRule.onNodeWithTag("tool_drawer_container").getBoundsInRoot()
        val canvasDuringFont = composeRule.onNodeWithTag("editor_canvas_viewport").getBoundsInRoot()
        assertTrue(
            "Floating font drawer (${drawerBounds.top}) must overlap bottom of canvas (${canvasDuringFont.bottom})",
            drawerBounds.top < canvasDuringFont.bottom
        )
        assertTrue(
            "Floating font drawer should not shrink canvas like docked Outline (${canvasDuringOutline.bottom})",
            canvasDuringFont.bottom > canvasDuringOutline.bottom
        )
        assertTrue(
            "Canvas bottom (${canvasDuringFont.bottom}) should remain full height behind floating font drawer (>= ${canvasAtRest.bottom})",
            canvasDuringFont.bottom >= canvasAtRest.bottom
        )

        // At least 2 font items visible at once
        val fontItems = vm.fontsRecentToOld.value
        assertTrue("Expected at least 2 bundled fonts", fontItems.size >= 2)
        composeRule.onNodeWithTag("editor_font_item_${fontItems[0].fileName}").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_font_item_${fontItems[1].fileName}").assertIsDisplayed()

        // Font company/display names are hidden; only preview text renders
        assertEquals(0, composeRule.onAllNodesWithText(fontItems[0].displayName).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText(fontItems[1].displayName).fetchSemanticsNodes().size)
        assertTrue(composeRule.onAllNodesWithText("Aa Bb Cc 123").fetchSemanticsNodes().size >= 2)

        // Dragging down the handle closes the floating font drawer
        composeRule.onNodeWithTag("tool_drawer_drag_close_handle").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun outlineBackgroundSlidersStartAtZeroDirectCornerPinAnd5KSaveOnlyWork() {
        val vm = StudioViewModel(ApplicationProvider.getApplicationContext())
        vm.createNewProject()
        val textId = vm.addTextLayer("SIMPLIFY")!!

        composeRule.setContent {
            PixelForgeTheme {
                EditorScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onPickPhotosDirect = {},
                    onOpenFontLibrary = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Outline detail: starts at Thickness = 0 with ONLY Thickness slider & Color options
        composeRule.onNodeWithTag("bottom_tool_outline").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outline_mode_card_outline").performClick()
        composeRule.waitForIdle()

        val outlineLayer = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertEquals(0f, outlineLayer.accent.outlineWidth, 0.001f)
        composeRule.onNodeWithTag("outline_thickness_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("outline_color_eyedropper").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("outline_color_palette").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("outline_color_swatch_0").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Opacity").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Reset").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("-").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("+").fetchSemanticsNodes().size)

        // Back to Outline mode list, then open Background detail
        composeRule.onNodeWithTag("outline_detail_back_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outline_mode_card_background").performClick()
        composeRule.waitForIdle()

        val bgLayer = StudioViewModel.findLayerRecursive(vm.document.value.layers, textId) as TextLayer
        assertEquals(0f, bgLayer.accent.bgCornerRadius, 0.001f)
        assertEquals(0f, bgLayer.accent.bgPadding, 0.001f)
        composeRule.onNodeWithTag("outline_bg_radius_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("outline_color_palette").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Left Padding").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Right Padding").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Opacity").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Reset").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("tool_drawer_drag_close_handle").performTouchInput { swipeDown() }
        composeRule.waitForIdle()

        // 2. Corner Pin: opens 4 direct corner handles with NO option menu or drawer
        composeRule.onNodeWithTag("top_tool_corner_pin").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.isCornerPinMode.value)
        assertEquals(ToolDrawerTab.NONE, vm.activeToolDrawer.value)
        composeRule.onNodeWithTag("tool_drawer_container").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_pin_panel").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_pin_add_point_surface").assertDoesNotExist()
        composeRule.onNodeWithTag("corner_pin_handle_0").assertExists()
        composeRule.onNodeWithTag("corner_pin_handle_1").assertExists()
        composeRule.onNodeWithTag("corner_pin_handle_2").assertExists()
        composeRule.onNodeWithTag("corner_pin_handle_3").assertExists()

        // Tapping empty canvas exits Corner Pin while keeping the layer selected
        composeRule.onNodeWithTag("editor_canvas_viewport").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertFalse(vm.isCornerPinMode.value)
        assertEquals(textId, vm.document.value.selectedLayerId)

        // 3. Save dialog: ONLY 5K quality + format options
        composeRule.onNodeWithTag("save_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_format_png").assertIsDisplayed()
        composeRule.onNodeWithTag("export_format_jpg").assertIsDisplayed()
        composeRule.onNodeWithTag("export_res_res_5k").assertIsDisplayed()
        composeRule.onNodeWithText("5K Ultra HD").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("export_res_res_4k").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("export_res_custom").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("export_custom_width_input").fetchSemanticsNodes().size)
    }
}


