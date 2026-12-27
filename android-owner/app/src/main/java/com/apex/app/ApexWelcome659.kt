package com.apex.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The existing brand artwork and actual profile name, without a sentence-ending dot. */
internal fun apexWelcomeName659(profileName:String?):String?=
    formatProfileDisplayName(profileName?.trim()?.trimEnd('.')?.trimEnd())

internal fun apexWelcomeText659(profileName:String?):String =
    apexWelcomeName659(profileName)?.let{it+"\nNasıl yardımcı olabilirim?"}?:"Nasıl yardımcı olabilirim?"

@Composable internal fun ApexWelcome659(profileName:String?,modifier:Modifier=Modifier){
    Column(modifier,horizontalAlignment=Alignment.CenterHorizontally){
        Image(painter=painterResource(R.drawable.apex_mark),contentDescription="APEX Yapay Zekâ Üssü",modifier=Modifier.size(96.dp).clip(RoundedCornerShape(20.dp)))
        Spacer(Modifier.height(22.dp))
        Text(apexWelcomeText659(profileName),color=TextMain,fontSize=24.sp,lineHeight=31.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center)
    }
}
