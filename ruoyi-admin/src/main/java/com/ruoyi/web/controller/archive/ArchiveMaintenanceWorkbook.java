package com.ruoyi.web.controller.archive;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchiveSettingsService;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.web.multipart.MultipartFile;

final class ArchiveMaintenanceWorkbook {
    static final List<String> DICTIONARY=List.of("字典类型","名称","编码","排序","状态");
    static final List<String> SETTING=List.of("参数编码","参数名称","类型","参数内容","排序","状态");
    private static List<List<String>> read(MultipartFile file,List<String> headers) {
        if(file==null||file.isEmpty()||file.getSize()>10*1024*1024)throw new ServiceException("请选择不超过10MB的Excel文件");
        try(var book=WorkbookFactory.create(file.getInputStream())) {
            var sheet=book.getSheetAt(0);var formatter=new DataFormatter();if(sheet.getLastRowNum()>1000)throw new ServiceException("每次最多导入1000行");
            if(sheet.getRow(0)==null)throw new ServiceException("表头缺失");
            for(int i=0;i<headers.size();i++)if(!headers.get(i).equals(formatter.formatCellValue(sheet.getRow(0).getCell(i)).strip()))throw new ServiceException("表头不正确，请使用下载的模板");
            var rows=new ArrayList<List<String>>();
            for(int n=1;n<=sheet.getLastRowNum();n++) {
                var source=sheet.getRow(n);var values=new ArrayList<String>();
                for(int i=0;i<headers.size();i++)values.add(source==null?"":formatter.formatCellValue(source.getCell(i)).strip());
                if(values.stream().anyMatch(v->!v.isEmpty()))rows.add(values);
            }return rows;
        }catch(ServiceException e){throw e;}catch(Exception e){throw new ServiceException("无法读取Excel文件");}
    }
    static List<ArchiveSettingsService.DictChange> dictionaries(MultipartFile file) {
        var result=new ArrayList<ArchiveSettingsService.DictChange>();int row=1;
        for(var cells:read(file,DICTIONARY)) {row++;try {result.add(new ArchiveSettingsService.DictChange(null,cells.get(0),cells.get(1),cells.get(2),enabled(cells.get(4)),order(cells.get(3)),null));}
            catch(RuntimeException e){throw new ServiceException("第"+row+"行格式无效");}}
        return result;
    }
    static List<ArchiveSettingsService.Change> settings(MultipartFile file) {
        var result=new ArrayList<ArchiveSettingsService.Change>();int row=1;
        for(var cells:read(file,SETTING)) {row++;try {result.add(new ArchiveSettingsService.Change(cells.get(0),cells.get(1),cells.get(2),JSON.parseObject(cells.get(3)),enabled(cells.get(5)),order(cells.get(4)),null));}
            catch(RuntimeException e){throw new ServiceException("第"+row+"行格式无效");}}
        return result;
    }
    private static int order(String value){if(!value.matches("0|[1-9][0-9]{0,9}"))throw new IllegalArgumentException();return Integer.parseInt(value);}
    private static boolean enabled(String value){return switch(value){case "启用"->true;case "停用"->false;default->throw new IllegalArgumentException();};}
}
