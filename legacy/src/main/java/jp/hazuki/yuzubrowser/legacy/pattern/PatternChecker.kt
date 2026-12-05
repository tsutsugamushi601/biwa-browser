package jp.hazuki.yuzubrowser.legacy.pattern

import jp.hazuki.yuzubrowser.legacy.utils.matcher.AbstractPatternChecker

abstract class PatternChecker protected constructor(pattern_action: PatternAction?) : AbstractPatternChecker<PatternAction>(pattern_action)
