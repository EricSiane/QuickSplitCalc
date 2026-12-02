package com.QuickSplitCalc;

import net.runelite.client.config.*;

@ConfigGroup("cashsplit")
public interface QuickSplitCalcConfig extends Config
{
	@ConfigItem(
			keyName = "enableSplitHelper",
			name = "Enable Split Helper",
			description = "Shows a clickable widget to auto-fill split amounts when trading",
			position = 0
	)
	default boolean enableSplitHelper()
	{
		return true;
	}

	@ConfigSection(
			name = "Rounding",
			description = "Options for rounding split amounts",
			position = 1
	)
	String roundingSection = "roundingSection";

	@ConfigItem(
			keyName = "roundedSplits",
			name = "Rounded Splits",
			description = "Display split amounts in rounded format (e.g., 21.3M instead of 21,345,988)",
			section = roundingSection,
			position = 0
	)
	default boolean roundedSplits()
	{
		return false;
	}

	@ConfigSection(
			name = "Item Splitting",
			description = "Options for splitting the Grand Exchange value of non-coin items",
			position = 3
	)
	String itemSplittingSection = "itemSplittingSection";

	@ConfigItem(
			keyName = "enableItemSplit",
			name = "Enable Item Split",
			description = "Adds a Split option to any item, calculating a split based on its Grand Exchange value",
			section = itemSplittingSection,
			position = 0
	)
	default boolean enableItemSplit()
	{
		return false;
	}

	@ConfigItem(
			keyName = "enableGeTax",
			name = "Deduct GE Tax (2%)",
			description = "Deducts the 2% Grand Exchange tax (capped at 5M per item) from an item's value before calculating its split",
			section = itemSplittingSection,
			position = 1
	)
	default boolean enableGeTax()
	{
		return false;
	}

	enum RoundingPlace
	{
		HUNDRED_THOUSAND("100,000"),
		TEN_THOUSAND("10,000"),
		ONE_THOUSAND("1,000");

		private final String name;
		RoundingPlace(String name) { this.name = name; }
		@Override
		public String toString() { return name; }
	}

	@ConfigItem(
			keyName = "roundingPlace",
			name = "Rounding Place",
			description = "Choose the place to round split amounts to",
			section = roundingSection,
			position = 1
	)
	default RoundingPlace roundingPlace()
	{
		return RoundingPlace.HUNDRED_THOUSAND;
	}

}
