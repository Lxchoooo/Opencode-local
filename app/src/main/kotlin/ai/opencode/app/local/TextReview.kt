package ai.opencode.app.local

/** Zero-context patches. A line includes its terminator, so accepting a patch never normalizes CRLF. */
internal class TextReview private constructor(val before:String, val after:String, val changes:List<Change>) {
    data class Change(val start:Int,val end:Int,val newStart:Int,val newEnd:Int,
                      val line:Int,val removed:Int,val nextLine:Int,val added:Int)
    fun apply(selected:Set<Int>):String {
        require(selected.all { it in changes.indices })
        return buildString {
            var cursor=0
            for ((i,c) in changes.withIndex()) {
                if (i !in selected) continue
                append(before,cursor,c.start)
                append(after,c.newStart,c.newEnd)
                cursor=c.end
            }
            append(before,cursor,before.length)
        }
    }
    fun patch(i:Int):String {
        val h=changes[i]
        fun mark(value:String,prefix:Char)=buildString {
            if (value.isNotEmpty()) {
                append(prefix)
                for ((index,c) in value.withIndex()) {
                    append(c)
                    if(c=='\n' && index<value.lastIndex) append(prefix)
                }
                if (!value.endsWith('\n')) append("\n\\ No newline at end of file\n")
            }
        }
        val start=if(h.removed==0) h.line else h.line+1
        val next=if(h.added==0) h.nextLine else h.nextLine+1
        return "@@ -$start,${h.removed} +$next,${h.added} @@\n"+
            mark(before.substring(h.start,h.end),'-')+mark(after.substring(h.newStart,h.newEnd),'+')
    }
    companion object {
        private fun offsets(value:String):IntArray {
            val n=value.count { it=='\n' } + if(value.isNotEmpty() && value.last()!='\n') 1 else 0
            require(n<=100000)
            val out=IntArray(n+1)
            var p=1
            value.forEachIndexed { i,c -> if(c=='\n') out[p++]=i+1 }
            out[n]=value.length
            return out
        }
        fun compare(before:String,after:String):TextReview {
            val a=offsets(before)
            val b=offsets(after)
            val n=a.lastIndex
            val m=b.lastIndex
            var first=0
            fun same(i:Int,j:Int):Boolean {
                val count=a[i+1]-a[i]
                return count==b[j+1]-b[j] && before.regionMatches(a[i],after,b[j],count)
            }
            while(first<n && first<m && same(first,first)) first++
            var x=n
            var y=m
            while(x>first && y>first && same(x-1,y-1)) { x--;y-- }
            val changes=mutableListOf<Change>()
            fun replace(i:Int,j:Int,k:Int,l:Int) {
                changes+=Change(a[i],a[k],b[j],b[l],i,k-i,j,l-j)
            }
            // Large windows are offered as a single replacement, never a quadratic allocation.
            if((x-first+1L)*(y-first+1L)>500000 || x==first || y==first) {
                if(x!=first || y!=first) replace(first,first,x,y)
            } else {
                val stride=y-first+1
                val table=IntArray((x-first+1)*stride)
                fun p(i:Int,j:Int)=(i-first)*stride+(j-first)
                for(i in x-1 downTo first) for(j in y-1 downTo first) {
                    table[p(i,j)]=if(same(i,j)) 1+table[p(i+1,j+1)] else maxOf(table[p(i+1,j)],table[p(i,j+1)])
                }
                var i=first
                var j=first
                while(i<x || j<y) {
                    if(i<x && j<y && same(i,j)) { i++; j++;continue }
                    val left=i
                    val right=j
                    while(i<x || j<y) {
                        if(i<x && j<y && same(i,j)) break
                        if(j==y || (i<x && table[p(i+1,j)]>=table[p(i,j+1)])) i++ else j++
                    }
                    replace(left,right,i,j)
                }
            }
            return TextReview(before,after,changes)
        }
    }
}
