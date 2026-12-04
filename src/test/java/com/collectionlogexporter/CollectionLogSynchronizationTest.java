package com.collectionlogexporter;

import com.google.gson.Gson;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.GameState;
import net.runelite.api.ItemComposition;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.ScriptEvent;
import net.runelite.api.StructComposition;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.hiscore.HiscoreClient;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Event-level tests with synthetic cache/widgets. These never start a game client. */
public class CollectionLogSynchronizationTest
{
	private static final String RUNEPROFILE_SYNC = "Sync (Right-click Search)";

	private final Client client = mock(Client.class);
	private final ClientThread clientThread = mock(ClientThread.class);
	private final ClientToolbar toolbar = mock(ClientToolbar.class);
	private final ConfigManager configManager = mock(ConfigManager.class);
	private final ItemManager itemManager = mock(ItemManager.class);
	private final HiscoreClient hiscoreClient = mock(HiscoreClient.class);
	private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
	private final Widget frame = mock(Widget.class);
	private final Widget searchButton = mock(Widget.class);
	private final Widget searchContainer = mock(Widget.class);
	private final AtomicInteger tick = new AtomicInteger();
	private final CollectionLogExporterPlugin plugin = new CollectionLogExporterPlugin();
	private ExporterPanel panel;

	@Before
	public void configureClient()
	{
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getTickCount()).thenAnswer(call -> tick.get());
		when(client.getWidget(InterfaceID.Collection.FRAME)).thenReturn(frame);
		when(frame.getText()).thenReturn("Collection Log - 2/3");
		when(client.getWidget(InterfaceID.Collection.SEARCH_TOGGLE)).thenReturn(searchButton);
		doAnswer(call -> ((BooleanSupplier) call.getArgument(0)).getAsBoolean())
			.when(clientThread).invokeLater(any(BooleanSupplier.class));

		// One synthetic boss page, still obtained through the production cache reader.
		EnumComposition tabs = mock(EnumComposition.class);
		StructComposition tab = mock(StructComposition.class);
		EnumComposition pages = mock(EnumComposition.class);
		StructComposition page = mock(StructComposition.class);
		EnumComposition items = mock(EnumComposition.class);
		when(client.getEnum(2102)).thenReturn(tabs);
		when(tabs.getIntVals()).thenReturn(new int[]{101});
		when(client.getStructComposition(101)).thenReturn(tab);
		when(tab.getIntValue(683)).thenReturn(201);
		when(client.getEnum(201)).thenReturn(pages);
		when(pages.getIntVals()).thenReturn(new int[]{301});
		when(client.getStructComposition(301)).thenReturn(page);
		when(page.getIntValue(690)).thenReturn(401);
		when(page.getStringValue(689)).thenReturn("Test boss");
		when(client.getEnum(401)).thenReturn(items);
		when(items.getIntVals()).thenReturn(new int[]{1001, 1002, 1003});
		when(itemManager.getItemComposition(anyInt())).thenAnswer(call ->
		{
			ItemComposition item = mock(ItemComposition.class);
			when(item.getName()).thenReturn("Item " + call.getArgument(0));
			return item;
		});

		Guice.createInjector(new AbstractModule()
		{
			@Override
			protected void configure()
			{
				bind(Client.class).toInstance(client);
				bind(ClientThread.class).toInstance(clientThread);
				bind(ClientToolbar.class).toInstance(toolbar);
				bind(ConfigManager.class).toInstance(configManager);
				bind(CollectionLogExporterConfig.class).toInstance(mock(CollectionLogExporterConfig.class));
				bind(Gson.class).toInstance(new Gson());
				bind(ItemManager.class).toInstance(itemManager);
				bind(ScheduledExecutorService.class).toInstance(executor);
				bind(HiscoreClient.class).toInstance(hiscoreClient);
			}
		}).injectMembers(plugin);
	}

	@After
	public void stopPlugin()
	{
		plugin.shutDown();
	}

	@Test
	public void openingAndWaitingCannotUnlockExportWithoutSavedOwnership() throws Exception
	{
		start(null);
		advanceTo(50);
		assertFalse(panel.isExportUnlocked());
		verifyNoInteractions(hiscoreClient);
	}

	@Test
	public void emptySearchTimeoutCannotValidateSavedOwnershipAndCanBeRetried() throws Exception
	{
		start("1001:4,1002:1");
		advanceTo(50);
		assertFalse(panel.isExportUnlocked());
		search();
		advanceTo(59);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("No item response"));
		verifyNoInteractions(hiscoreClient);

		search();
		transmit(1001, 4);
		transmit(1002, 1);
		advanceTo(63);
		assertTrue(panel.isExportUnlocked());
	}

	@Test
	public void passiveItemsWithoutSearchRemainLockedButPreserveConfirmedOwnership() throws Exception
	{
		start("1001:4");
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(50);
		assertFalse(panel.isExportUnlocked());
		verify(configManager, atLeastOnce()).setRSProfileConfiguration(
			CollectionLogExporterConfig.GROUP, "obtainedQuantities", "1001:4,1002:1");
	}

	@Test
	public void partialResponseCannotBorrowSavedItemsOrEraseThem() throws Exception
	{
		start("1001:4,1002:1");
		search();
		transmit(1001, 5);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("could not be verified"));
		verify(configManager, atLeastOnce()).setRSProfileConfiguration(
			CollectionLogExporterConfig.GROUP, "obtainedQuantities", "1001:5,1002:1");
	}

	@Test
	public void fullSearchResponseUnlocksOnlyAfterSettlingWithoutKcCoverage() throws Exception
	{
		start(null);
		MenuOptionClicked search = search();
		assertFalse(search.isConsumed());
		transmit(1001, 1);
		advanceTo(1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
		advanceTo(5);
		assertTrue(panel.isExportUnlocked());
		assertTrue(panel.countText().contains("Official log: 2 / 3"));
		assertFalse(panel.isPageChecked("Test boss"));
		verify(client, never()).runScript(any());
		verify(client, never()).menuAction(anyInt(), anyInt(), any(MenuAction.class),
			anyInt(), anyInt(), anyString(), nullable(String.class));
		verifyNoInteractions(executor, hiscoreClient);
	}

	@Test
	public void backOtherWidgetsAndConsumedSearchCannotArmCapture() throws Exception
	{
		start(null);
		plugin.onMenuOptionClicked(menu("Back", InterfaceID.Collection.SEARCH_TOGGLE));
		plugin.onMenuOptionClicked(menu("Search", InterfaceID.Collection.FRAME));
		MenuOptionClicked consumed = menu("Search", InterfaceID.Collection.SEARCH_TOGGLE);
		consumed.consume();
		plugin.onMenuOptionClicked(consumed);
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(50);
		assertFalse(panel.isExportUnlocked());
	}

	@Test
	public void waitingPromptTracksTheVisibleSearchActionUntilCaptureStarts() throws Exception
	{
		start(null);
		assertTrue(panel.statusText().contains("<b>Search</b>"));

		showRuneProfileButton();
		advanceTo(1);
		assertTrue(panel.statusText().contains("Left-click <b>RuneProfile</b>"));
		assertFalse(panel.isExportUnlocked());

		when(searchButton.getActions()).thenReturn(new String[]{"Search"});
		advanceTo(2);
		assertTrue(panel.statusText().contains("<b>Search</b>"));
		search();
		showRuneProfileButton();
		transmit(1001, 1);
		advanceTo(3);
		assertTrue(panel.statusText().contains("Receiving whole-log items"));
		transmit(1002, 1);
		advanceTo(7);
		assertTrue(panel.isExportUnlocked());
	}

	@Test
	public void runeProfileDefaultSyncUsesFreshItemsAfterTheSearchViewCloses() throws Exception
	{
		showRuneProfileButton();
		start("1001:4");
		assertTrue(panel.statusText().contains("Left-click <b>RuneProfile</b>"));

		MenuOptionClicked click = menu(RUNEPROFILE_SYNC, InterfaceID.Collection.SEARCH_TOGGLE);
		plugin.onMenuOptionClicked(click);
		completeSearchToggle();
		when(searchContainer.isHidden()).thenReturn(true);
		plugin.onScriptPostFired(new ScriptPostFired(4084));
		transmit(1001, 1);
		advanceTo(1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
		advanceTo(5);
		assertTrue(panel.isExportUnlocked());
		assertFalse(click.isConsumed());
		verify(configManager, atLeastOnce()).setRSProfileConfiguration(
			CollectionLogExporterConfig.GROUP, "obtainedQuantities", "1001:4,1002:1");
		verify(client, never()).createScriptEventBuilder(any());
		verify(client, never()).runScript(any());
		verify(client, never()).menuAction(anyInt(), anyInt(), any(MenuAction.class),
			anyInt(), anyInt(), anyString(), nullable(String.class));
	}

	@Test
	public void runeProfileSyncRequiresTheVisibleReplacementControl() throws Exception
	{
		start(null);
		plugin.onMenuOptionClicked(menu(RUNEPROFILE_SYNC, InterfaceID.Collection.SEARCH_TOGGLE));
		showRuneProfileButton();
		plugin.onMenuOptionClicked(menu(RUNEPROFILE_SYNC, InterfaceID.Collection.FRAME));
		MenuOptionClicked consumed = menu(RUNEPROFILE_SYNC, InterfaceID.Collection.SEARCH_TOGGLE);
		consumed.consume();
		plugin.onMenuOptionClicked(consumed);
		when(searchContainer.isHidden()).thenReturn(false);
		plugin.onMenuOptionClicked(menu(RUNEPROFILE_SYNC, InterfaceID.Collection.SEARCH_TOGGLE));
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
	}

	@Test
	public void runeProfileDefaultSyncCannotUseSavedOwnershipWhenNoItemsArrive() throws Exception
	{
		showRuneProfileButton();
		start("1001:4,1002:1");
		plugin.onMenuOptionClicked(menu(RUNEPROFILE_SYNC, InterfaceID.Collection.SEARCH_TOGGLE));
		advanceTo(9);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("No item response"));
		assertTrue(panel.statusText().contains("Right-click"));
	}

	@Test
	public void runeProfileSearchStartsCaptureWhenTheNativeSearchViewOpens() throws Exception
	{
		start("1001:4");
		showRuneProfileButton();
		MenuOptionClicked click = customMenu("Search");
		plugin.onMenuOptionClicked(click);
		flushEdt();
		assertFalse(panel.statusText().contains("Receiving whole-log items"));
		assertFalse(click.isConsumed());

		completeSearchToggle();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(3);
		assertFalse(panel.isExportUnlocked());
		advanceTo(4);
		assertTrue(panel.isExportUnlocked());
		verify(configManager, atLeastOnce()).setRSProfileConfiguration(
			CollectionLogExporterConfig.GROUP, "obtainedQuantities", "1001:4,1002:1");
		verify(client, never()).createScriptEventBuilder(any());
		verify(client, never()).runScript(any());
		verify(client, never()).menuAction(anyInt(), anyInt(), any(MenuAction.class),
			anyInt(), anyInt(), anyString(), nullable(String.class));
	}

	@Test
	public void runeProfileSearchCannotUseItemsReceivedBeforeTheToggle() throws Exception
	{
		start("1001:4,1002:1");
		showRuneProfileButton();
		plugin.onMenuOptionClicked(customMenu("Search"));
		transmit(1001, 1);
		completeSearchToggle();
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("could not be verified"));
		assertTrue(panel.statusText().contains("Right-click"));
	}

	@Test
	public void runeProfileTimeoutOffersTheNativeSearchWorkaround() throws Exception
	{
		showRuneProfileButton();
		start("1001:4,1002:1");
		assertTrue(panel.statusText().contains("Left-click <b>RuneProfile</b>"));
		plugin.onMenuOptionClicked(customMenu("Search"));
		completeSearchToggle();
		advanceTo(9);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("No item response"));
		assertTrue(panel.statusText().contains("Right-click"));

		when(searchButton.getActions()).thenReturn(new String[]{"Search"});
		search();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(13);
		assertTrue(panel.isExportUnlocked());
	}

	@Test
	public void unrelatedOrConsumedCustomSearchCannotArmCapture() throws Exception
	{
		start(null);
		when(client.getWidget(InterfaceID.Collection.SEARCH_CONTAINER)).thenReturn(searchContainer);
		when(searchContainer.isHidden()).thenReturn(true);
		plugin.onMenuOptionClicked(customMenu("Search"));
		completeSearchToggle();

		showRuneProfileButton();
		MenuOptionClicked consumed = customMenu("Search");
		plugin.onMenuOptionClicked(consumed);
		// A later menu subscriber may consume it before the callback runs.
		consumed.consume();
		completeSearchToggle();

		showRuneProfileButton();
		plugin.onMenuOptionClicked(customMenu("Sync RuneProfile"));
		completeSearchToggle();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
		verifyNoInteractions(hiscoreClient);
	}

	@Test
	public void replacementClickCannotMatchALaterOrNonOpeningToggle() throws Exception
	{
		start(null);
		showRuneProfileButton();
		plugin.onMenuOptionClicked(customMenu("Search"));
		when(client.getGameCycle()).thenReturn(1);
		completeSearchToggle();

		showRuneProfileButton();
		plugin.onMenuOptionClicked(customMenu("Search"));
		plugin.onScriptPostFired(new ScriptPostFired(4084));
		completeSearchToggle();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
	}

	@Test
	public void runeProfileSearchRejectsAnotherPlayersLog() throws Exception
	{
		start(null);
		showRuneProfileButton();
		plugin.onMenuOptionClicked(customMenu("Search"));
		when(client.getVarbitValue(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN)).thenReturn(1);
		completeSearchToggle();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
		verify(configManager, never()).setRSProfileConfiguration(anyString(), anyString(), anyString());
	}

	@Test
	public void malformedAndNonpositiveTransmissionsStillTimeOut() throws Exception
	{
		start(null);
		search();
		plugin.onScriptPreFired(new ScriptPreFired(4100));
		transmitArguments(new Object[]{4100, "1001", 1});
		transmitArguments(new Object[]{4100, 1001});
		transmit(1001, 0);
		transmit(-1, 1);
		advanceTo(9);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("No item response"));
	}

	@Test
	public void closedLogAndLateItemsCannotCompleteAnInterruptedSearch() throws Exception
	{
		start(null);
		search();
		transmit(1001, 1);
		when(client.getWidget(InterfaceID.Collection.FRAME)).thenReturn(null);
		advanceTo(1);
		transmit(1002, 1);
		advanceTo(10);
		assertFalse(panel.isExportUnlocked());
		assertTrue(panel.statusText().contains("interrupted"));
	}

	@Test
	public void adventureLogRevokesReadinessAndIgnoresOtherPlayersItems() throws Exception
	{
		start(null);
		search();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertTrue(panel.isExportUnlocked());
		when(client.getVarbitValue(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN)).thenReturn(1);
		transmit(1003, 1);
		advanceTo(5);
		assertFalse(panel.isExportUnlocked());
		when(client.getVarbitValue(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN)).thenReturn(0);
		advanceTo(10);
		assertFalse(panel.isExportUnlocked());
		verify(configManager, atLeastOnce()).setRSProfileConfiguration(
			CollectionLogExporterConfig.GROUP, "obtainedQuantities", "1001:1,1002:1");
	}

	@Test
	public void logoutRequiresFreshSearchAndFreshItems() throws Exception
	{
		start(null);
		search();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertTrue(panel.isExportUnlocked());
		GameStateChanged logout = new GameStateChanged();
		logout.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(logout);
		advanceTo(50);
		assertFalse(panel.isExportUnlocked());
		search();
		advanceTo(59);
		assertFalse(panel.isExportUnlocked());
	}

	@Test
	public void failedRefreshCannotKeepThePreviousSnapshotUnlocked() throws Exception
	{
		start(null);
		search();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertTrue(panel.isExportUnlocked());
		when(client.getEnum(2102)).thenReturn(null);
		search();
		advanceTo(50);
		assertFalse(panel.isExportUnlocked());
	}

	@Test
	public void missingOfficialProgressDoesNotAcceptAnUnverifiableResponse() throws Exception
	{
		start(null);
		when(frame.getText()).thenReturn("");
		search();
		transmit(1001, 1);
		transmit(1002, 1);
		advanceTo(4);
		assertFalse(panel.isExportUnlocked());
	}

	private void start(String savedOwnership) throws Exception
	{
		when(configManager.getRSProfileConfiguration(
			CollectionLogExporterConfig.GROUP, "obtainedQuantities")).thenReturn(savedOwnership);
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				plugin.startUp();
			}
			catch (Exception exception)
			{
				throw new RuntimeException(exception);
			}
		});
		ArgumentCaptor<NavigationButton> navigation = ArgumentCaptor.forClass(NavigationButton.class);
		verify(toolbar).addNavigation(navigation.capture());
		panel = (ExporterPanel) navigation.getValue().getPanel();
		WidgetLoaded loaded = new WidgetLoaded();
		loaded.setGroupId(InterfaceID.COLLECTION);
		plugin.onWidgetLoaded(loaded);
		flushEdt();
	}

	private MenuOptionClicked search() throws Exception
	{
		MenuOptionClicked event = menu("Search", InterfaceID.Collection.SEARCH_TOGGLE);
		plugin.onMenuOptionClicked(event);
		flushEdt();
		return event;
	}

	private static MenuOptionClicked menu(String option, int widgetId)
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getType()).thenReturn(MenuAction.CC_OP);
		when(entry.getIdentifier()).thenReturn(1);
		when(entry.getParam1()).thenReturn(widgetId);
		when(entry.getOption()).thenReturn(option);
		return new MenuOptionClicked(entry);
	}

	private void showRuneProfileButton()
	{
		when(searchButton.getActions()).thenReturn(new String[]{RUNEPROFILE_SYNC});
		when(client.getWidget(InterfaceID.Collection.SEARCH_CONTAINER)).thenReturn(searchContainer);
		when(searchContainer.isHidden()).thenReturn(true);
	}

	private void completeSearchToggle()
	{
		when(searchContainer.isHidden()).thenReturn(false);
		plugin.onScriptPostFired(new ScriptPostFired(4084));
	}

	private static MenuOptionClicked customMenu(String option)
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getType()).thenReturn(MenuAction.RUNELITE);
		when(entry.getOption()).thenReturn(option);
		return new MenuOptionClicked(entry);
	}

	private void transmit(int itemId, int quantity)
	{
		transmitArguments(new Object[]{4100, itemId, quantity});
	}

	private void transmitArguments(Object[] arguments)
	{
		ScriptEvent script = mock(ScriptEvent.class);
		when(script.getArguments()).thenReturn(arguments);
		ScriptPreFired event = new ScriptPreFired(4100);
		event.setScriptEvent(script);
		plugin.onScriptPreFired(event);
	}

	private void advanceTo(int targetTick) throws Exception
	{
		while (tick.get() < targetTick)
		{
			tick.incrementAndGet();
			plugin.onGameTick(new GameTick());
		}
		flushEdt();
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
