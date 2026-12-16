package com.QuickSplitCalc;

import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.MenuAction;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.VarClientIntChanged;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetPositionMode;
import net.runelite.api.widgets.WidgetSizeMode;
import net.runelite.api.widgets.WidgetTextAlignment;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.api.ChatMessageType;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.chatbox.ChatboxPanelManager;
import net.runelite.client.callback.ClientThread;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.Locale;

@Slf4j
@PluginDescriptor(
        name = "QuickSplitCalc",
        description = "Calculate cash splits between multiple players",
        tags = {"cash", "split", "coins", "money"},
        configName = "QuickSplitCalc"
)
public class QuickSplitCalcPlugin extends Plugin {
    @Inject
    private Client client;

    @Inject
    private ChatMessageManager chatMessageManager;

    @Inject
    private QuickSplitCalcConfig config;

    @Inject
    private ChatboxPanelManager chatboxPanelManager;

    @Inject
    private ClientThread clientThread;

    @Inject
    private ItemManager itemManager;

    @Inject
    private Gson gson;

    private int lastSplitAmount = 0;
    private int numberOfPeople = 0;
    private int totalTrades = 0;
    private int tradesRemaining = 0;
    private Widget splitTextWidget = null;

    private static final int MOUSE_OFF_TEXT_COLOR = 0x00008B;
    private static final int MOUSE_OVER_TEXT_COLOR = 0x00FFFF;
    private static final double GE_TAX_RATE = 0.02;
    private static final long GE_TAX_CAP = 5_000_000;
    private static final String SPLIT_EXPORT_COMMAND = "splitexport";
    private static final String SPLIT_IMPORT_COMMAND = "splitimport";

    @Provides
    QuickSplitCalcConfig provideConfig(ConfigManager configManager) {
        return configManager.getConfig(QuickSplitCalcConfig.class);
    }

    @Override
    protected void shutDown() {
        clientThread.invoke(this::removeSplitTextWidget);
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event) {
        if (event.getGameState() == GameState.LOGIN_SCREEN) {
            lastSplitAmount = 0;
            numberOfPeople = 0;
            totalTrades = 0;
            tradesRemaining = 0;
        }
    }

    @Subscribe
    public void onCommandExecuted(CommandExecuted event) {
        // "::" commands are intercepted by the client before being sent anywhere,
        // so these never reach chat or leave the local client.
        if (event.getCommand().equalsIgnoreCase(SPLIT_EXPORT_COMMAND)) {
            exportSplit();
        } else if (event.getCommand().equalsIgnoreCase(SPLIT_IMPORT_COMMAND)) {
            importSplit();
        }
    }

    @Subscribe
    public void onMenuEntryAdded(MenuEntryAdded event) {
        if (event.getType() != MenuAction.CC_OP.getId() &&
                event.getType() != MenuAction.CC_OP_LOW_PRIORITY.getId()) {
            return;
        }

        if (event.getActionParam1() != InterfaceID.Inventory.ITEMS) {
            return;
        }

        int itemId = event.getItemId();
        boolean isCoinLike = itemId == ItemID.COINS || itemId == ItemID.PLATINUM;

        if (!isCoinLike && !config.enableItemSplit()) {
            return;
        }

        // getItemPrice resolves charged items to their tradeable uncharged form, so price > 0 lets them through
        if (!isCoinLike
                && !itemManager.getItemComposition(itemManager.canonicalize(itemId)).isTradeable()
                && itemManager.getItemPrice(itemId) <= 0) {
            return;
        }

        for (net.runelite.api.MenuEntry entry : client.getMenuEntries()) {
            if (entry.getOption().equals("Split")) {
                return;
            }
        }

        net.runelite.api.Menu subMenu = client.createMenuEntry(-1)
                .setOption("Split")
                .setTarget(event.getTarget())
                .setType(MenuAction.RUNELITE)
                .setParam0(event.getActionParam0())
                .setParam1(event.getActionParam1())
                .createSubMenu();

        createQuickSplitEntry(subMenu, 2, event, itemId);
        createQuickSplitEntry(subMenu, 3, event, itemId);
        createQuickSplitEntry(subMenu, 4, event, itemId);
        createQuickSplitEntry(subMenu, 5, event, itemId);

        subMenu.createMenuEntry(0)
                .setOption("X")
                .setTarget("Players")
                .setType(MenuAction.RUNELITE)
                .onClick(menuEntry -> handleCustomSplit(menuEntry, event.getActionParam0(), itemId));

        if (isCoinLike && config.enableSplitHelper() && lastSplitAmount > 0 && tradesRemaining > 0) {
            subMenu.createMenuEntry(0)
                    .setOption("<col=ff0000>Clear Split</col>")
                    .setTarget("")
                    .setType(MenuAction.RUNELITE)
                    .onClick(menuEntry -> clearSplit());
        }
    }

    @Subscribe
    public void onChatMessage(ChatMessage event) {
        if (event.getType() != ChatMessageType.TRADE) {
            return;
        }

        String message = event.getMessage();

        if (message.contains("Accepted trade.")) {
            if (lastSplitAmount > 0 && tradesRemaining > 0) {
                tradesRemaining--;
                int currentTrade = totalTrades - tradesRemaining;
                log.debug("Trade accepted - Trades remaining: {} (Trade {}/{})", tradesRemaining, currentTrade, totalTrades);

                if (tradesRemaining <= 0) {
                    log.debug("All trades complete - clearing split data");
                    lastSplitAmount = 0;
                    numberOfPeople = 0;
                    totalTrades = 0;
                    tradesRemaining = 0;
                }
            }
        }
    }



    @Subscribe
    public void onVarClientIntChanged(VarClientIntChanged event) {
        if (event.getIndex() == VarClientID.MESLAYERMODE) {
            int inputType = client.getVarcIntValue(VarClientID.MESLAYERMODE);

            log.debug("VarClientID.MESLAYERMODE changed to: {}", inputType);
            log.debug("Current state - lastSplitAmount: {}, tradesRemaining: {}", lastSplitAmount, tradesRemaining);

            if (inputType == 7) {
                clientThread.invokeLater(() -> {
                    Widget chatboxTitle = client.getWidget(InterfaceID.Chatbox.MES_TEXT);
                    if (chatboxTitle != null) {
                        String titleText = chatboxTitle.getText();
                        log.debug("Chatbox title: '{}'", titleText);

                        if (lastSplitAmount > 0 && tradesRemaining > 0) {
                            log.debug("Conditions met - attempting to create widget");
                            if (titleText != null && titleText.equals("Enter amount:")) {
                                int currentTrade = totalTrades - tradesRemaining + 1;
                                log.debug("Creating split text widget for trade {}/{}", currentTrade, totalTrades);
                                createSplitTextWidget();
                            }
                        } else {
                            log.debug("Conditions NOT met - lastSplitAmount: {}, tradesRemaining: {}",
                                    lastSplitAmount, tradesRemaining);
                        }
                    }
                });
            } else if (inputType == 0) {
                removeSplitTextWidget();
            }
        }
    }

    private void createQuickSplitEntry(net.runelite.api.Menu parentMenu, int numPeople, MenuEntryAdded event, int itemId) {
        parentMenu.createMenuEntry(0)
                .setOption(String.valueOf(numPeople))
                .setTarget("Players")
                .setType(MenuAction.RUNELITE)
                .onClick(menuEntry -> performSplit(event.getActionParam0(), numPeople, itemId));
    }

    private String formatSplitAmount(long splitAmount, int roundingValue) {
        double millions = splitAmount / 1_000_000.0;
        int decimals;
        if (roundingValue == 100_000) {
            decimals = 1;
        } else if (roundingValue == 10_000) {
            decimals = 2;
        } else {
            decimals = 3;
        }
        return String.format(Locale.US, "%." + decimals + "fM", millions);
    }

    private String formatNumber(long number, NumberFormat formatter, boolean isSplitAmount, int roundingValue) {
        if (!config.roundedSplits() || !isSplitAmount) {
            return formatter.format(number);
        }
        if (number >= 1_000_000) {
            return formatSplitAmount(number, roundingValue);
        }
        return formatter.format(number);
    }

    private void performSplit(int inventorySlot, int numPeople, int itemId) {
        ItemContainer inventory = client.getItemContainer(InventoryID.INV);
        Item slotItem = inventory == null ? null : inventory.getItem(inventorySlot);
        if (slotItem == null || slotItem.getId() != itemId) {
            sendConsoleMessage("The item to split is no longer in that inventory slot.");
            return;
        }
        int quantity = slotItem.getQuantity();
        NumberFormat formatter = NumberFormat.getInstance(Locale.US);

        boolean isCoins = itemId == ItemID.COINS;
        boolean isCoinLike = isCoins || itemId == ItemID.PLATINUM;
        long stackSize;
        String unitSuffix = isCoins ? "coins" : (isCoinLike ? "platinum tokens" : "gp");
        String itemName = null;
        if (isCoinLike) {
            stackSize = quantity;
        } else {
            long unitPrice = itemManager.getItemPrice(itemId);
            if (config.enableGeTax()) {
                unitPrice -= Math.min((long) (unitPrice * GE_TAX_RATE), GE_TAX_CAP);
            }
            stackSize = unitPrice * quantity;
            itemName = itemManager.getItemComposition(itemId).getName();
        }

        long splitAmount = stackSize / numPeople;
        long remainder = stackSize % numPeople;

        int roundingValue = 1_000;
        if (config.roundedSplits()) {
            switch (config.roundingPlace()) {
                case HUNDRED_THOUSAND:
                    roundingValue = 100_000;
                    break;
                case TEN_THOUSAND:
                    roundingValue = 10_000;
                    break;
                case ONE_THOUSAND:
                default:
                    roundingValue = 1_000;
                    break;
            }
            if (splitAmount >= roundingValue) {
                splitAmount = (splitAmount / roundingValue) * roundingValue;
                remainder = stackSize - (splitAmount * numPeople);
            }
        }

        String splitDisplay = formatNumber(splitAmount, formatter, true, roundingValue);

        ChatMessageBuilder messageBuilder = new ChatMessageBuilder();
        if (!isCoinLike) {
            messageBuilder.append(ChatColorType.NORMAL)
                    .append(itemName)
                    .append(config.enableGeTax() ? " value after 2% GE tax (" : " value (");
        }
        messageBuilder.append(ChatColorType.HIGHLIGHT)
                .append(formatter.format(stackSize))
                .append(ChatColorType.NORMAL)
                .append(" ")
                .append(unitSuffix);
        if (!isCoinLike) {
            messageBuilder.append(")");
        }
        messageBuilder.append(" split between ")
                .append(ChatColorType.HIGHLIGHT)
                .append(String.valueOf(numPeople))
                .append(ChatColorType.NORMAL)
                .append(" people: ")
                .append(ChatColorType.HIGHLIGHT)
                .append(splitDisplay)
                .append(ChatColorType.NORMAL)
                .append(" " + unitSuffix + " each");

        String message = messageBuilder.build();

        chatMessageManager.queue(QueuedMessage.builder()
                .type(ChatMessageType.CONSOLE)
                .runeLiteFormattedMessage(message)
                .build());

        if (remainder > 0) {
            String remainderMsg = new ChatMessageBuilder()
                    .append(ChatColorType.NORMAL)
                    .append("Remainder: ")
                    .append(ChatColorType.HIGHLIGHT)
                    .append(formatter.format(remainder) + " " + unitSuffix)
                    .build();

            chatMessageManager.queue(QueuedMessage.builder()
                    .type(ChatMessageType.CONSOLE)
                    .runeLiteFormattedMessage(remainderMsg)
                    .build());
        }

        // a trade box cannot hold more than an int, so skip the helper for bigger splits
        if (config.enableSplitHelper() && splitAmount <= Integer.MAX_VALUE) {
            lastSplitAmount = (int) splitAmount;
            numberOfPeople = numPeople;
            totalTrades = numPeople - 1;
            tradesRemaining = totalTrades;

            log.debug("Split calculated - Amount: {}, People: {}, Total trades: {}, Trades remaining: {}",
                    lastSplitAmount, numberOfPeople, totalTrades, tradesRemaining);

            String helperMessage = new ChatMessageBuilder()
                    .append(ChatColorType.NORMAL)
                    .append("Split helper active for the next ")
                    .append(ChatColorType.HIGHLIGHT)
                    .append(String.valueOf(totalTrades))
                    .append(ChatColorType.NORMAL)
                    .append(totalTrades == 1 ? " trade" : " trades")
                    .build();

            chatMessageManager.queue(QueuedMessage.builder()
                    .type(ChatMessageType.CONSOLE)
                    .runeLiteFormattedMessage(helperMessage)
                    .build());
        }
    }

    private void handleCustomSplit(net.runelite.api.MenuEntry menuEntry, int inventorySlot, int itemId) {
        clientThread.invokeLater(() -> {
            chatboxPanelManager.openTextInput("How many people to split between? ")
                    .onDone((input) -> {
                        clientThread.invokeLater(() -> {
                            if (input == null || input.isEmpty()) {
                                return;
                            }

                            try {
                                int numPeople = Integer.parseInt(input);
                                if (numPeople > 1) {
                                    performSplit(inventorySlot, numPeople, itemId);
                                }
                            } catch (NumberFormatException e) {
                            }
                        });
                        return true;
                    })
                    .build();
        });
    }

    private void clearSplit() {
        log.debug("Clearing split data - was at trade {}/{}", (totalTrades - tradesRemaining + 1), totalTrades);

        int tradesLeft = tradesRemaining;
        int amount = lastSplitAmount;

        lastSplitAmount = 0;
        numberOfPeople = 0;
        totalTrades = 0;
        tradesRemaining = 0;

        removeSplitTextWidget();

        String clearMessage = new ChatMessageBuilder()
                .append(ChatColorType.NORMAL)
                .append("Split helper cleared (")
                .append(ChatColorType.HIGHLIGHT)
                .append(String.format("%,d", amount))
                .append(ChatColorType.NORMAL)
                .append(" gp, ")
                .append(ChatColorType.HIGHLIGHT)
                .append(String.valueOf(tradesLeft))
                .append(ChatColorType.NORMAL)
                .append(tradesLeft == 1 ? " trade remaining)" : " trades remaining)")
                .build();

        chatMessageManager.queue(QueuedMessage.builder()
                .type(ChatMessageType.CONSOLE)
                .runeLiteFormattedMessage(clearMessage)
                .build());
    }

    private void createSplitTextWidget() {
        // Only show the split helper if the trade window is open (Trademain)
        Widget tradeWindow = client.getWidget(InterfaceID.Trademain.WHOLESCREEN);
        if (tradeWindow == null || tradeWindow.isHidden()) {
            log.debug("Trade window not open, not creating split widget");
            return;
        }

        Widget chatboxContainer = client.getWidget(InterfaceID.Chatbox.MES_LAYER);
        if (chatboxContainer == null) {
            log.warn("Chatbox container is null, cannot create widget");
            return;
        }

        removeSplitTextWidget();

        splitTextWidget = chatboxContainer.createChild(-1, WidgetType.TEXT);

        // Calculate current trade number based on updated tradesRemaining
        // (which was decremented by onChatMessage after the previous trade)
        int currentTrade = totalTrades - tradesRemaining + 1;
        String formattedAmount = String.format("%,d", lastSplitAmount);
        String tradeCounter = currentTrade + "/" + totalTrades + " Trade" + (totalTrades == 1 ? "" : "s");

        splitTextWidget.setText("Set to Split Amount: " + formattedAmount + " gp (" + tradeCounter + ")");

        log.debug("Created split widget with text: {} (tradesRemaining: {})", splitTextWidget.getText(), tradesRemaining);

        splitTextWidget.setTextColor(MOUSE_OFF_TEXT_COLOR);
        splitTextWidget.setFontId(495);
        splitTextWidget.setXPositionMode(WidgetPositionMode.ABSOLUTE_CENTER);
        splitTextWidget.setYPositionMode(WidgetPositionMode.ABSOLUTE_TOP);
        splitTextWidget.setOriginalX(0);
        splitTextWidget.setOriginalY(40);
        splitTextWidget.setOriginalHeight(20);
        splitTextWidget.setXTextAlignment(WidgetTextAlignment.CENTER);
        splitTextWidget.setWidthMode(WidgetSizeMode.MINUS);

        splitTextWidget.setAction(0, "Fill amount");
        splitTextWidget.setHasListener(true);
        splitTextWidget.setOnOpListener((JavaScriptCallback) ev -> {
            log.debug("Split widget clicked - filling trade amount: {}", lastSplitAmount);
            fillTradeAmount(lastSplitAmount);
        });

        splitTextWidget.setOnMouseRepeatListener((JavaScriptCallback) ev ->
                splitTextWidget.setTextColor(MOUSE_OVER_TEXT_COLOR)
        );
        splitTextWidget.setOnMouseLeaveListener((JavaScriptCallback) ev ->
                splitTextWidget.setTextColor(MOUSE_OFF_TEXT_COLOR)
        );

        Widget chatboxTitle = client.getWidget(InterfaceID.Chatbox.MES_TEXT);
        if (chatboxTitle != null) {
            chatboxTitle.setOriginalY(chatboxTitle.getOriginalY() + 12);
            chatboxTitle.revalidate();
        }

        Widget chatboxInput = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
        if (chatboxInput != null) {
            chatboxInput.setOriginalY(chatboxInput.getOriginalY() + 12);
            chatboxInput.revalidate();
        }

        splitTextWidget.revalidate();
    }

    private void removeSplitTextWidget() {
        if (splitTextWidget != null) {
            log.debug("Removing split text widget");
            splitTextWidget.setHidden(true);

            Widget chatboxTitle = client.getWidget(InterfaceID.Chatbox.MES_TEXT);
            if (chatboxTitle != null) {
                chatboxTitle.setOriginalY(chatboxTitle.getOriginalY() - 12);
                chatboxTitle.revalidate();
            }

            Widget chatboxInput = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
            if (chatboxInput != null) {
                chatboxInput.setOriginalY(chatboxInput.getOriginalY() - 12);
                chatboxInput.revalidate();
            }

            splitTextWidget = null;
        }
    }

    private void fillTradeAmount(int amount) {
        Widget chatboxInputWidget = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
        if (chatboxInputWidget != null) {
            chatboxInputWidget.setText(String.valueOf(amount) + "*");
            client.setVarcStrValue(VarClientID.MESLAYERINPUT, String.valueOf(amount));
            log.debug("Filled trade amount: {}", amount);
        } else {
            log.warn("Could not fill trade amount - chatbox input widget is null");
        }
    }

    private void exportSplit() {
        if (lastSplitAmount <= 0 || tradesRemaining <= 0) {
            sendConsoleMessage("You have no active split to export.");
            return;
        }

        SplitData data = new SplitData(lastSplitAmount, numberOfPeople, totalTrades, tradesRemaining);
        String json = gson.toJson(data);

        Toolkit.getDefaultToolkit()
                .getSystemClipboard()
                .setContents(new StringSelection(json), null);

        sendConsoleMessage("Split copied to clipboard (" + String.format("%,d", lastSplitAmount)
                + " gp, " + tradesRemaining + "/" + totalTrades + " trades remaining).");
    }

    private void importSplit() {
        if (!config.enableSplitHelper()) {
            sendConsoleMessage("Enable the Split Helper setting to import a split.");
            return;
        }

        String clipboardText;
        try {
            clipboardText = (String) Toolkit.getDefaultToolkit()
                    .getSystemClipboard()
                    .getData(DataFlavor.stringFlavor);
        } catch (IOException | UnsupportedFlavorException e) {
            sendConsoleMessage("Unable to read system clipboard.");
            log.warn("Error reading clipboard", e);
            return;
        }

        if (clipboardText == null || clipboardText.trim().isEmpty()) {
            sendConsoleMessage("Clipboard does not contain a split to import.");
            return;
        }

        SplitData data;
        try {
            data = gson.fromJson(clipboardText, SplitData.class);
        } catch (JsonSyntaxException e) {
            data = null;
        }

        if (data == null || data.lastSplitAmount <= 0 || data.numberOfPeople <= 0
                || data.totalTrades <= 0 || data.tradesRemaining <= 0
                || data.tradesRemaining > data.totalTrades) {
            sendConsoleMessage("Clipboard does not contain a valid split to import.");
            return;
        }

        lastSplitAmount = data.lastSplitAmount;
        numberOfPeople = data.numberOfPeople;
        totalTrades = data.totalTrades;
        tradesRemaining = data.tradesRemaining;

        log.debug("Split imported - Amount: {}, People: {}, Total trades: {}, Trades remaining: {}",
                lastSplitAmount, numberOfPeople, totalTrades, tradesRemaining);

        sendConsoleMessage("Split imported (" + String.format("%,d", lastSplitAmount)
                + " gp, " + tradesRemaining + "/" + totalTrades + " trades remaining).");
    }

    private void sendConsoleMessage(String message) {
        chatMessageManager.queue(QueuedMessage.builder()
                .type(ChatMessageType.CONSOLE)
                .runeLiteFormattedMessage(message)
                .build());
    }

    private static class SplitData {
        private final int lastSplitAmount;
        private final int numberOfPeople;
        private final int totalTrades;
        private final int tradesRemaining;

        private SplitData(int lastSplitAmount, int numberOfPeople, int totalTrades, int tradesRemaining) {
            this.lastSplitAmount = lastSplitAmount;
            this.numberOfPeople = numberOfPeople;
            this.totalTrades = totalTrades;
            this.tradesRemaining = tradesRemaining;
        }
    }
}
