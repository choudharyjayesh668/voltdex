package com.jayesh.voltdex.ui.navigation

import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.ui.screens.AdminScreen
import com.jayesh.voltdex.ui.screens.BrandsScreen
import com.jayesh.voltdex.ui.screens.HomeScreen
import com.jayesh.voltdex.ui.screens.ProductDetailsScreen
import com.jayesh.voltdex.ui.screens.ProfileScreen
import com.jayesh.voltdex.ui.screens.SavedProductsScreen
import com.jayesh.voltdex.ui.screens.SearchScreen
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.AdminViewModel
import com.jayesh.voltdex.viewmodel.HomeViewModel
import com.jayesh.voltdex.viewmodel.ProductDetailsViewModel
import com.jayesh.voltdex.viewmodel.SavedProductsViewModel
import com.jayesh.voltdex.viewmodel.SearchViewModel
import com.jayesh.voltdex.viewmodel.SettingsViewModel

enum class BottomNavDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    HOME(
        route = "home",
        label = "Home",
        icon = Icons.Outlined.Home
    ),
    SEARCH(
        route = "search",
        label = "Search",
        icon = Icons.Outlined.GridView
    ),
    SAVED(
        route = "saved",
        label = "Saved",
        icon = Icons.Outlined.BookmarkBorder
    ),
    PROFILE(
        route = "profile",
        label = "Profile",
        icon = Icons.Outlined.PersonOutline
    )
}

object VoltDexRoutes {
    const val BRANDS = "brands"
    const val ADMIN = "admin"
    const val SEARCH_PATTERN =
        "search?query={query}&companyId={companyId}&category={category}&autoFocus={autoFocus}"
    const val PRODUCT_DETAIL_PATTERN = "product/{productId}"

    fun search(
        query: String = "",
        companyId: Long? = null,
        category: String? = null,
        autoFocus: Boolean = false
    ): String {
        val encodedQuery = Uri.encode(query)
        val encodedCategory = Uri.encode(category.orEmpty())
        val companyArg = companyId ?: -1L
        return "search?query=$encodedQuery&companyId=$companyArg&category=$encodedCategory&autoFocus=$autoFocus"
    }

    fun productDetail(productId: Long): String = "product/$productId"
}

@Composable
fun VoltDexApp(
    userId: String = "",
    userEmail: String? = null,
    isOwner: Boolean = false,
    onSignOut: () -> Unit = {}
) {
    // Key navigation graph by userId + isOwner so switching accounts or losing owner
    // privilege immediately discards the entire previous back stack.
    androidx.compose.runtime.key(userId, isOwner) {
        val navController = rememberNavController()
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route

        val activeTab = when (currentRoute) {
            BottomNavDestination.HOME.route -> BottomNavDestination.HOME
            VoltDexRoutes.SEARCH_PATTERN -> BottomNavDestination.SEARCH
            BottomNavDestination.SAVED.route -> BottomNavDestination.SAVED
            BottomNavDestination.PROFILE.route -> BottomNavDestination.PROFILE
            else -> null
        }
        val showBottomBar = activeTab != null

        // Preserve tab state and scroll positions across bottom bar switches
        val homeViewModel: HomeViewModel = viewModel(key = "home_$userId")
        val savedViewModel: SavedProductsViewModel = viewModel(key = "saved_$userId")
        val settingsViewModel: SettingsViewModel = viewModel(key = "settings_$userId")

        // Keep browsing history in this signed-in graph only. Discard stale prices on sync.
        val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
        val viewed = remember(userId, homeState.syncState.catalogueVersion, homeState.isRealCatalogue) {
            mutableStateListOf<Product>()
        }
        val homeListState = rememberLazyListState()
        val savedListState = rememberLazyListState()
        val profileListState = rememberLazyListState()

        val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val floatingBottomClearance = VoltDexDimens.FloatingNavBottomClearance + navBarBottomInset

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            val contentInsetModifier = if (showBottomBar) {
                Modifier.windowInsetsPadding(
                    WindowInsets(
                        left = 0,
                        top = 0,
                        right = 0,
                        bottom = 0
                    )
                ).padding(
                    top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
                )
            } else {
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
            }

            NavHost(
                navController = navController,
                startDestination = BottomNavDestination.HOME.route,
                modifier = Modifier
                    .fillMaxSize()
                    .then(contentInsetModifier),
                enterTransition = { fadeIn(animationSpec = tween(durationMillis = 180)) },
                exitTransition = { fadeOut(animationSpec = tween(durationMillis = 180)) },
                popEnterTransition = { fadeIn(animationSpec = tween(durationMillis = 180)) },
                popExitTransition = { fadeOut(animationSpec = tween(durationMillis = 180)) }
            ) {
                composable(BottomNavDestination.HOME.route) {
                    HomeScreen(
                        uiState = homeState,
                        recentlyViewed = viewed.toList(),
                        onProductClick = { navController.navigate(VoltDexRoutes.productDetail(it)) },
                        listState = homeListState,
                        signedInEmail = userEmail,
                        onProfileClick = {
                            navController.navigate(BottomNavDestination.PROFILE.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onSearchBarClick = {
                            navController.navigate(VoltDexRoutes.search(autoFocus = true))
                        },
                        onRecentSearchClick = { query ->
                            navController.navigate(VoltDexRoutes.search(query = query, autoFocus = false))
                        },
                        onRemoveRecentSearch = homeViewModel::removeRecentSearch,
                        onClearRecentSearches = homeViewModel::clearRecentSearches,
                        onBrandClick = { company ->
                            navController.navigate(
                                VoltDexRoutes.search(companyId = company.id, autoFocus = false)
                            )
                        },
                        onViewAllBrandsClick = {
                            navController.navigate(VoltDexRoutes.BRANDS)
                        },
                        onCategoryClick = { category ->
                            navController.navigate(
                                VoltDexRoutes.search(category = category.name, autoFocus = false)
                            )
                        },
                        onRetry = homeViewModel::loadHomeData,
                        onRetrySync = homeViewModel::retrySync,
                        bottomContentPadding = floatingBottomClearance
                    )
                }

                composable(VoltDexRoutes.BRANDS) {
                    val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
                    BrandsScreen(
                        uiState = uiState,
                        onBack = { navController.popBackStack() },
                        onBrandClick = { company ->
                            navController.navigate(
                                VoltDexRoutes.search(companyId = company.id, autoFocus = false)
                            )
                        },
                        onRetry = homeViewModel::loadHomeData
                    )
                }

                composable(
                    route = VoltDexRoutes.SEARCH_PATTERN,
                    arguments = listOf(
                        navArgument("query") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                        navArgument("companyId") {
                            type = NavType.LongType
                            defaultValue = -1L
                        },
                        navArgument("category") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                        navArgument("autoFocus") {
                            type = NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { backStackEntry ->
                    val initialQuery = backStackEntry.arguments?.getString("query").orEmpty()
                    val rawCompanyId = backStackEntry.arguments?.getLong("companyId") ?: -1L
                    val initialCompanyId = rawCompanyId.takeIf { it > 0L }
                    val initialCategory = backStackEntry.arguments?.getString("category")
                        ?.takeIf { it.isNotBlank() }
                    val autoFocus = backStackEntry.arguments?.getBoolean("autoFocus") ?: false

                    val searchViewModel: SearchViewModel = viewModel(backStackEntry)
                    LaunchedEffect(Unit) {
                        searchViewModel.initialize(
                            initialQuery = initialQuery,
                            initialCompanyId = initialCompanyId,
                            initialCategory = initialCategory
                        )
                    }

                    val uiState by searchViewModel.uiState.collectAsStateWithLifecycle()
                    SearchScreen(
                        uiState = uiState,
                        autoFocusKeyboard = autoFocus,
                        onBack = { navController.popBackStack() },
                        onQueryChange = searchViewModel::onQueryChange,
                        onClearQuery = searchViewModel::onClearQuery,
                        onSearchSubmitted = searchViewModel::onSearchSubmitted,
                        onRecentSearchSelected = searchViewModel::onRecentSearchSelected,
                        onRemoveRecentSearch = homeViewModel::removeRecentSearch,
                        onClearRecentSearches = homeViewModel::clearRecentSearches,
                        onBrandSelected = searchViewModel::onBrandFilterSelected,
                        onCategorySelected = searchViewModel::onCategoryFilterSelected,
                        onColourSelected = searchViewModel::onColourFilterSelected,
                        onPriceSelected = searchViewModel::onPriceFilterSelected,
                        onSortSelected = searchViewModel::onSortSelected,
                        onClearAllFilters = searchViewModel::clearAllFilters,
                        onLoadNextPage = searchViewModel::loadNextPage,
                        onProductClick = { productId ->
                            searchViewModel.onProductOpened()
                            navController.navigate(VoltDexRoutes.productDetail(productId))
                        },
                        onToggleFavourite = searchViewModel::toggleFavourite,
                        onRetry = searchViewModel::retry,
                        bottomContentPadding = floatingBottomClearance
                    )
                }

                composable(
                    route = VoltDexRoutes.PRODUCT_DETAIL_PATTERN,
                    arguments = listOf(
                        navArgument("productId") { type = NavType.LongType }
                    )
                ) { backStackEntry ->
                    val productId = backStackEntry.arguments?.getLong("productId") ?: -1L
                    val detailsViewModel: ProductDetailsViewModel = viewModel(backStackEntry)
                    LaunchedEffect(productId) {
                        detailsViewModel.loadProduct(productId)
                    }

                    val uiState by detailsViewModel.uiState.collectAsStateWithLifecycle()
                    val product = uiState.detail?.product
                    LaunchedEffect(product) {
                        if (product != null && product.isAvailable) {
                            viewed.removeAll { it.id == product.id }
                            viewed.add(0, product)
                            if (viewed.size > 2) viewed.removeAt(viewed.lastIndex)
                        }
                    }
                    ProductDetailsScreen(
                        uiState = uiState,
                        onBack = { navController.popBackStack() },
                        onToggleFavourite = detailsViewModel::toggleFavourite,
                        onBuildShareText = detailsViewModel::buildShareText,
                        onRetry = detailsViewModel::retry
                    )
                }

                composable(BottomNavDestination.SAVED.route) {
                    val uiState by savedViewModel.uiState.collectAsStateWithLifecycle()
                    SavedProductsScreen(
                        uiState = uiState,
                        listState = savedListState,
                        onQueryChange = savedViewModel::onQueryChange,
                        onProductClick = { productId ->
                            navController.navigate(VoltDexRoutes.productDetail(productId))
                        },
                        onRemoveFavourite = savedViewModel::removeFavourite,
                        bottomContentPadding = floatingBottomClearance
                    )
                }

                composable(BottomNavDestination.PROFILE.route) {
                    val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
                    ProfileScreen(
                        uiState = uiState,
                        listState = profileListState,
                        signedInEmail = userEmail,
                        isOwner = isOwner,
                        onOpenAdmin = {
                            if (isOwner) {
                                navController.navigate(VoltDexRoutes.ADMIN) {
                                    launchSingleTop = true
                                }
                            }
                        },
                        onSelectTheme = settingsViewModel::setThemeMode,
                        onClearSearchHistory = settingsViewModel::clearSearchHistory,
                        onCheckForUpdates = settingsViewModel::checkForUpdates,
                        onSignOut = onSignOut,
                        bottomContentPadding = floatingBottomClearance
                    )
                }

                if (isOwner) {
                    composable(VoltDexRoutes.ADMIN) {
                        val adminViewModel: AdminViewModel = viewModel(key = "admin_$userId")
                        val adminUiState by adminViewModel.uiState.collectAsStateWithLifecycle()
                        AdminScreen(
                            uiState = adminUiState,
                            viewModel = adminViewModel,
                            onReturnToCatalogue = {
                                navController.popBackStack()
                            },
                            onSignOut = onSignOut
                        )
                    }
                }
            }

            if (activeTab != null) {
                VoltDexFloatingBottomNav(
                    activeDestination = activeTab,
                    onSelect = { destination ->
                        when {
                            destination == activeTab -> Unit
                            destination == BottomNavDestination.HOME -> {
                                if (!navController.popBackStack(BottomNavDestination.HOME.route, inclusive = false)) {
                                    navController.navigate(BottomNavDestination.HOME.route) {
                                        launchSingleTop = true
                                    }
                                }
                            }
                            destination == BottomNavDestination.SEARCH -> {
                                navController.navigate(VoltDexRoutes.search(autoFocus = false)) {
                                    popUpTo(BottomNavDestination.HOME.route) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                            else -> {
                                navController.navigate(destination.route) {
                                    popUpTo(BottomNavDestination.HOME.route) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
fun VoltDexFloatingBottomNav(
    activeDestination: BottomNavDestination,
    onSelect: (BottomNavDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val extendedColors = VoltDexThemeTokens.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(VoltDexDimens.FloatingNavHeight),
        shape = RoundedCornerShape(50),
        color = extendedColors.navBar,
        shadowElevation = 8.dp,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavDestination.entries.forEach { destination ->
                val isSelected = destination == activeDestination
                val interactionSource = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(VoltDexDimens.MinTouchTarget)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) extendedColors.navActiveContainer else androidx.compose.ui.graphics.Color.Transparent
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 24.dp),
                            role = Role.Tab,
                            onClick = { onSelect(destination) }
                        )
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                            contentDescription = destination.label
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = null,
                        tint = if (isSelected) {
                            extendedColors.navActiveContent
                        } else {
                            extendedColors.navInactiveContent
                        },
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
        }
    }
}
