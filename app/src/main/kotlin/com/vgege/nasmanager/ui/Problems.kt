package com.vgege.nasmanager.ui

import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.Format
import com.vgege.nasmanager.core.form.Problem
import com.vgege.nasmanager.core.form.Reason
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn

/** Its name, or what it is when the NAS gives it none. */
val Field.title: String
    get() = label.ifEmpty {
        when (type) {
            is FieldType.Group -> tr(R.string.shape_object)
            is FieldType.Items -> tr(R.string.list)
            is FieldType.Number -> tr(R.string.shape_number)
            FieldType.Flag -> tr(R.string.shape_flag)
            is FieldType.Text -> tr(R.string.shape_text)
            else -> "JSON"
        }
    }

val Problem.message: String
    get() {
        val what = when (val reason = reason) {
            Reason.Missing -> return tr(R.string.problem_missing, field.title)
            Reason.Unclear -> return tr(R.string.problem_unclear, field.title)
            Reason.NotAnOption -> tr(R.string.problem_not_an_option)
            Reason.NotAVariant -> tr(R.string.problem_not_a_variant)
            Reason.Hidden -> tr(R.string.problem_hidden)
            is Reason.TooShort -> trn(R.plurals.at_least_characters, reason.least, reason.least)
            is Reason.TooLong -> trn(R.plurals.at_most_characters, reason.most, reason.most)
            is Reason.Malformed -> reason.help ?: when (reason.format) {
                Format.Address -> tr(R.string.problem_address)
                Format.Ip -> tr(R.string.problem_ip)
                Format.AbsolutePath -> tr(R.string.problem_path)
                null -> tr(R.string.problem_format)
            }
            Reason.NotANumber -> tr(R.string.problem_not_a_number)
            Reason.NotWhole -> tr(R.string.problem_not_whole)
            is Reason.TooLow -> tr(R.string.problem_too_low, reason.least)
            is Reason.TooHigh -> tr(R.string.problem_too_high, reason.most)
            is Reason.TooFew -> tr(R.string.problem_too_few, reason.least)
            is Reason.TooMany -> tr(R.string.problem_too_many, reason.most)
            Reason.NotJson -> tr(R.string.problem_not_json)
            Reason.NotAnObject -> tr(R.string.problem_not_an_object)
            Reason.NotAList -> tr(R.string.problem_not_a_list)
        }
        return tr(R.string.problem_with, field.title, what)
    }
