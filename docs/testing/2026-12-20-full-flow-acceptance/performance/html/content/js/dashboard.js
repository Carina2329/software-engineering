/*
   Licensed to the Apache Software Foundation (ASF) under one or more
   contributor license agreements.  See the NOTICE file distributed with
   this work for additional information regarding copyright ownership.
   The ASF licenses this file to You under the Apache License, Version 2.0
   (the "License"); you may not use this file except in compliance with
   the License.  You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
*/
var showControllersOnly = false;
var seriesFilter = "";
var filtersOnlySampleSeries = true;

/*
 * Add header in statistics table to group metrics by category
 * format
 *
 */
function summaryTableHeader(header) {
    var newRow = header.insertRow(-1);
    newRow.className = "tablesorter-no-sort";
    var cell = document.createElement('th');
    cell.setAttribute("data-sorter", false);
    cell.colSpan = 1;
    cell.innerHTML = "Requests";
    newRow.appendChild(cell);

    cell = document.createElement('th');
    cell.setAttribute("data-sorter", false);
    cell.colSpan = 3;
    cell.innerHTML = "Executions";
    newRow.appendChild(cell);

    cell = document.createElement('th');
    cell.setAttribute("data-sorter", false);
    cell.colSpan = 7;
    cell.innerHTML = "Response Times (ms)";
    newRow.appendChild(cell);

    cell = document.createElement('th');
    cell.setAttribute("data-sorter", false);
    cell.colSpan = 1;
    cell.innerHTML = "Throughput";
    newRow.appendChild(cell);

    cell = document.createElement('th');
    cell.setAttribute("data-sorter", false);
    cell.colSpan = 2;
    cell.innerHTML = "Network (KB/sec)";
    newRow.appendChild(cell);
}

/*
 * Populates the table identified by id parameter with the specified data and
 * format
 *
 */
function createTable(table, info, formatter, defaultSorts, seriesIndex, headerCreator) {
    var tableRef = table[0];

    // Create header and populate it with data.titles array
    var header = tableRef.createTHead();

    // Call callback is available
    if(headerCreator) {
        headerCreator(header);
    }

    var newRow = header.insertRow(-1);
    for (var index = 0; index < info.titles.length; index++) {
        var cell = document.createElement('th');
        cell.innerHTML = info.titles[index];
        newRow.appendChild(cell);
    }

    var tBody;

    // Create overall body if defined
    if(info.overall){
        tBody = document.createElement('tbody');
        tBody.className = "tablesorter-no-sort";
        tableRef.appendChild(tBody);
        var newRow = tBody.insertRow(-1);
        var data = info.overall.data;
        for(var index=0;index < data.length; index++){
            var cell = newRow.insertCell(-1);
            cell.innerHTML = formatter ? formatter(index, data[index]): data[index];
        }
    }

    // Create regular body
    tBody = document.createElement('tbody');
    tableRef.appendChild(tBody);

    var regexp;
    if(seriesFilter) {
        regexp = new RegExp(seriesFilter, 'i');
    }
    // Populate body with data.items array
    for(var index=0; index < info.items.length; index++){
        var item = info.items[index];
        if((!regexp || filtersOnlySampleSeries && !info.supportsControllersDiscrimination || regexp.test(item.data[seriesIndex]))
                &&
                (!showControllersOnly || !info.supportsControllersDiscrimination || item.isController)){
            if(item.data.length > 0) {
                var newRow = tBody.insertRow(-1);
                for(var col=0; col < item.data.length; col++){
                    var cell = newRow.insertCell(-1);
                    cell.innerHTML = formatter ? formatter(col, item.data[col]) : item.data[col];
                }
            }
        }
    }

    // Add support of columns sort
    table.tablesorter({sortList : defaultSorts});
}

$(document).ready(function() {

    // Customize table sorter default options
    $.extend( $.tablesorter.defaults, {
        theme: 'blue',
        cssInfoBlock: "tablesorter-no-sort",
        widthFixed: true,
        widgets: ['zebra']
    });

    var data = {"OkPercent": 100.0, "KoPercent": 0.0};
    var dataset = [
        {
            "label" : "FAIL",
            "data" : data.KoPercent,
            "color" : "#FF6347"
        },
        {
            "label" : "PASS",
            "data" : data.OkPercent,
            "color" : "#9ACD32"
        }];
    $.plot($("#flot-requests-summary"), dataset, {
        series : {
            pie : {
                show : true,
                radius : 1,
                label : {
                    show : true,
                    radius : 3 / 4,
                    formatter : function(label, series) {
                        return '<div style="font-size:8pt;text-align:center;padding:2px;color:white;">'
                            + label
                            + '<br/>'
                            + Math.round10(series.percent, -2)
                            + '%</div>';
                    },
                    background : {
                        opacity : 0.5,
                        color : '#000'
                    }
                }
            }
        },
        legend : {
            show : true
        }
    });

    // Creates APDEX table
    createTable($("#apdexTable"), {"supportsControllersDiscrimination": true, "overall": {"data": [0.999271137026239, 500, 1500, "Total"], "isController": false}, "titles": ["Apdex", "T (Toleration threshold)", "F (Frustration threshold)", "Label"], "items": [{"data": [1.0, 500, 1500, "文件下载路径 - 不存在文件"], "isController": false}, {"data": [1.0, 500, 1500, "前端登录静态页面"], "isController": false}, {"data": [1.0, 500, 1500, "EP-001 登录 - 空凭据探测"], "isController": false}, {"data": [1.0, 500, 1500, "EP-067 图片验证码 - 非法场景探测"], "isController": false}, {"data": [1.0, 500, 1500, "EP-068 邮件 OTP - 空请求探测"], "isController": false}, {"data": [0.5, 500, 1500, "初始化线程安全计数器"], "isController": false}, {"data": [1.0, 500, 1500, "普通业务 API"], "isController": false}, {"data": [1.0, 500, 1500, "至少两次有效 429 且 trace_id 不同"], "isController": false}, {"data": [1.0, 500, 1500, "分片上传路径 - 不存在任务"], "isController": false}, {"data": [1.0, 500, 1500, "EP-071 找回密码申请 - 空请求探测"], "isController": false}, {"data": [1.0, 500, 1500, "文件批量上传路径 - 空请求"], "isController": false}]}, function(index, item){
        switch(index){
            case 0:
                item = item.toFixed(3);
                break;
            case 1:
            case 2:
                item = formatDuration(item);
                break;
        }
        return item;
    }, [[0, 0]], 3);

    // Create statistics table
    createTable($("#statisticsTable"), {"supportsControllersDiscrimination": true, "overall": {"data": ["Total", 686, 0, 0.0, 7.679300291545176, 0, 636, 3.0, 11.0, 25.649999999999977, 83.13, 456.1170212765958, 225.27491792719414, 85.08560505319149], "isController": false}, "titles": ["Label", "#Samples", "FAIL", "Error %", "Average", "Min", "Max", "Median", "90th pct", "95th pct", "99th pct", "Transactions/s", "Received", "Sent"], "items": [{"data": ["文件下载路径 - 不存在文件", 60, 0, 0.0, 3.300000000000001, 2, 11, 3.0, 4.899999999999999, 6.8999999999999915, 11.0, 158.73015873015873, 97.50124007936508, 29.916914682539684], "isController": false}, {"data": ["前端登录静态页面", 60, 0, 0.0, 13.566666666666665, 5, 90, 8.0, 14.899999999999999, 87.59999999999997, 90.0, 92.02453987730061, 60.570839723926376, 13.929495782208589], "isController": false}, {"data": ["EP-001 登录 - 空凭据探测", 96, 0, 0.0, 19.927083333333336, 1, 88, 2.0, 71.3, 76.74999999999996, 88.0, 192.7710843373494, 71.75577309236948, 35.579819277108435], "isController": false}, {"data": ["EP-067 图片验证码 - 非法场景探测", 96, 0, 0.0, 4.1875000000000036, 0, 16, 2.0, 15.0, 15.0, 16.0, 366.412213740458, 146.45455629770993, 66.9131679389313], "isController": false}, {"data": ["EP-068 邮件 OTP - 空请求探测", 96, 0, 0.0, 2.395833333333334, 1, 11, 2.0, 3.299999999999997, 6.0, 11.0, 398.34024896265555, 143.68840767634856, 80.91286307053942], "isController": false}, {"data": ["初始化线程安全计数器", 1, 0, 0.0, 636.0, 636, 636, 636.0, 636.0, 636.0, 636.0, 1.5723270440251573, 0.0, 0.0], "isController": false}, {"data": ["普通业务 API", 60, 0, 0.0, 3.816666666666666, 2, 11, 3.0, 6.899999999999999, 11.0, 11.0, 143.54066985645932, 88.1709778708134, 23.129111842105264], "isController": false}, {"data": ["至少两次有效 429 且 trace_id 不同", 1, 0, 0.0, 38.0, 38, 38, 38.0, 38.0, 38.0, 38.0, 26.31578947368421, 1.773231907894737, 0.0], "isController": false}, {"data": ["分片上传路径 - 不存在任务", 60, 0, 0.0, 3.2999999999999994, 2, 11, 3.0, 5.0, 6.949999999999996, 11.0, 153.4526854219949, 103.70044757033247, 32.51878196930946], "isController": false}, {"data": ["EP-071 找回密码申请 - 空请求探测", 96, 0, 0.0, 4.1145833333333375, 1, 32, 2.0, 12.599999999999994, 25.14999999999999, 32.0, 410.2564102564102, 152.62753739316238, 82.53205128205127], "isController": false}, {"data": ["文件批量上传路径 - 空请求", 60, 0, 0.0, 3.5833333333333335, 2, 11, 3.0, 5.799999999999997, 10.0, 11.0, 146.6992665036675, 99.13661369193154, 27.21959046454768], "isController": false}]}, function(index, item){
        switch(index){
            // Errors pct
            case 3:
                item = item.toFixed(2) + '%';
                break;
            // Mean
            case 4:
            // Mean
            case 7:
            // Median
            case 8:
            // Percentile 1
            case 9:
            // Percentile 2
            case 10:
            // Percentile 3
            case 11:
            // Throughput
            case 12:
            // Kbytes/s
            case 13:
            // Sent Kbytes/s
                item = item.toFixed(2);
                break;
        }
        return item;
    }, [[0, 0]], 0, summaryTableHeader);

    // Create error table
    createTable($("#errorsTable"), {"supportsControllersDiscrimination": false, "titles": ["Type of error", "Number of errors", "% in errors", "% in all samples"], "items": []}, function(index, item){
        switch(index){
            case 2:
            case 3:
                item = item.toFixed(2) + '%';
                break;
        }
        return item;
    }, [[1, 1]]);

        // Create top5 errors by sampler
    createTable($("#top5ErrorsBySamplerTable"), {"supportsControllersDiscrimination": false, "overall": {"data": ["Total", 686, 0, "", "", "", "", "", "", "", "", "", ""], "isController": false}, "titles": ["Sample", "#Samples", "#Errors", "Error", "#Errors", "Error", "#Errors", "Error", "#Errors", "Error", "#Errors", "Error", "#Errors"], "items": [{"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}, {"data": [], "isController": false}]}, function(index, item){
        return item;
    }, [[0, 0]], 0);

});
