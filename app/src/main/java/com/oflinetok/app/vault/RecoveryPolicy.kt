package com.oflinetok.app.vault

/** Single-question records for new enrollment; legacy three-question records remain usable. */
internal object RecoveryPolicy{
    fun supports(count:Int)=count==1||count==3
    fun validQuestions(questions:List<String>):Boolean =
        supports(questions.size)&&questions.all{it.isNotBlank()&&it.trim().length<=120}&&questions.map{it.trim()}.distinct().size==questions.size
    fun validAnswers(answers:List<String>):Boolean {
        if(!supports(answers.size))return false
        val clean=answers.map{it.trim()}
        return if(clean.size==1)clean.single().length in 1..200
        else clean.all{it.length in 8..200}&&clean.distinct().size==3
    }
}
