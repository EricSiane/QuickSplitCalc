# Quick Split Calc
A simple little plugin that adds a Split Option to your stack of coins and will tell you how much each person gets of a split


# Features
- Split Option in right-click menu of coin;  Quickly Select between 2-5 Players or enter your custom team size  
![splitcoins.png](images/splitcoins.png)![xplayers.png](images/xplayers.png)
- Rounding Mode Toggle; Choose to round split amounts to the nearest 100, 10, or 1 thousands  
![roundedsplit.png](images/roundedsplit.png)
![roundingimage.png](images/roundingimage.png)  
- Split Helper; Shows a small overlay with the split amount in your Offer-X screen  
![splithelper.png](images/splithelper.png)




# Change Log
## v1.2.4 - Bug Fixes and more
- Fixed an oversight if split amount was lower than the rounding place would result in 0
- Fixed tax calculations on a stack of items.
- Removed the split option from untradeable items
- Technical changes - Moved to gamevals

## v1.2.0 - Update - New Features
- Reorganized the Plugin config menu
- Made it so Plat Tokens can be split like coins.
- Added Item Splitting: Adds 2 config checks Enable Item Split and Deduct GE Tax(2%). This adds the split option to any item and will calculate based on current GE price and if Deduct Tax is also checked will take that into account when splitting(Caps at 5m)
- Added 2 chat commands `::splitexport` & `::splitimport`. This allows for quickly transferring split information between clients

## v1.1.1 - Bug Fixes
- Fixed a bug where Split Helper would show in menus outside of trade windows
- Changed behavior of Split Helper to only update trade counter on successful trades

## v1.1.0 - Update - Stuff that Should have been in 1.0
- Updated Rounding Mode feature to round split amounts to the 100, 10, or 1 thousands place in Config Menu
- Added Split Helper and its Option to disable in the config menu

## V1.0.0 - Initial Release
- Added Split Option to coin stack right-click menu
- Added Team Size input field
- Added Rounding Mode toggle
