package com.prudnikweb.hypernova.ui.session

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainWordsTest {
    @Test fun headingsLoseTheirMarksAndEndAsSentences() {
        assertEquals("Getting the kettle on. Fill it first", plainWords("## Getting the kettle on\nFill it first"))
        assertEquals("Deep one. after", plainWords("###### Deep one\nafter"))
        assertEquals("Ready? go", plainWords("# Ready?\ngo"))
        assertEquals("Steps: boil", plainWords("### Steps:\nboil"))
    }

    @Test fun quotesLoseTheMarkAndOneSpace() {
        assertEquals("wise owls hoot tight fit", plainWords("> wise owls hoot\n>tight fit"))
    }

    @Test fun everyListMarkGoesAndEachItemIsASentence() {
        assertEquals("apricots. figs. dates.", plainWords("- apricots\n* figs\n-   dates"))
        assertEquals("first. second.", plainWords("1. first\n12) second"))
        assertEquals("already done.", plainWords("- already done."))
    }

    @Test fun plusItemsLoseTheirMarkButOnlyTheListedStartsGetAFullStop() {
        assertEquals("plums then", plainWords("+ plums\nthen"))
    }

    @Test fun taskBoxesGo() {
        assertEquals("water the fern. feed the cat. post the letter.", plainWords("- [ ] water the fern\n- [x] feed the cat\n- [X] post the letter"))
    }

    @Test fun quotedListAndTaskTogether() {
        assertEquals("pack the tent", plainWords("> - [ ] pack the tent"))
    }

    @Test fun fencedBlocksOfBothKindsAreLeftOut() {
        assertEquals("before after", plainWords("before\n```python\nprint('x')\n```\nafter"))
        assertEquals("one two", plainWords("one\n~~~\nsecret\n~~~\ntwo"))
        assertEquals("start", plainWords("start\n   ```\nnever closed\nstill code"))
    }

    @Test fun tablesBecomeCellsAndTheRuleLineGoes() {
        assertEquals("Fruit, Price Pear, 3 coins", plainWords("| Fruit | Price |\n|:------|----:|\n| Pear  | 3 coins |"))
        assertEquals("a, b", plainWords("| a | b"))
    }

    @Test fun linksAndPicturesBecomeTheirWords() {
        assertEquals("Read the guide and look at a heron", plainWords("Read [the guide](https://example.org/g) and look at ![a heron](heron.png)"))
    }

    @Test fun strongLosesItsMarks() {
        assertEquals("this is loud and also loud", plainWords("this is **loud** and __also loud__"))
    }

    @Test fun emphasisLosesItsMarksOnlyOutsideWords() {
        assertEquals("a quiet word and another", plainWords("a *quiet* word and _another_"))
        assertEquals("keep snake_case_name and 2*3*4", plainWords("keep snake_case_name and 2*3*4"))
    }

    @Test fun backticksGo() {
        assertEquals("run make test now", plainWords("run `make test` now"))
    }

    @Test fun joiningLinesAndBlankLines() {
        assertEquals("one two\nthree", plainWords("one\ntwo\n\n\n\nthree"))
        assertEquals("first", plainWords("\n\n   \nfirst\n\n"))
        assertEquals("a b", plainWords("  a  \n\t b "))
    }

    @Test fun headingThenParagraphs() {
        assertEquals("Plan.\nDo this.\nThen that", plainWords("# Plan\n\nDo this.\n\nThen that"))
        assertEquals("Plan. Do this. Then that", plainWords("# Plan\nDo this.\nThen that"))
    }

    @Test fun nothingLeftIsEmpty() {
        assertEquals("", plainWords("```\nonly code\n```"))
        assertEquals("", plainWords(""))
    }
}
