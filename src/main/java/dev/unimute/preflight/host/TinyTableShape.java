package dev.unimute.preflight.host;

import java.util.List;

/**
 * tiny v2 头行里读出来的表形态：命名空间列表，以及<b>成员描述符属于哪个命名空间</b>。
 *
 * <p>为什么要有它：tiny v2 的成员行只有一个描述符栏（{@code field-desc-a}/{@code method-desc-a}），
 * 它按语法属于命名空间 0，<b>不是</b>目标命名空间的拼写。这个事实必须写进产物自证——消费方若按目标命名空间
 * 去拼描述符键，整片成员查不到，而表本身完全合法，谁也不会觉得是自己读错了。
 *
 * <p>三张映射表（{@code srg→intermediary}、{@code mojmap→intermediary}、{@code mojmap→srg}）的出证都用它，
 * 免得下一份表再写一遍、写歪一次。
 */
record TinyTableShape(String header, List<String> namespaces) {

    static TinyTableShape of(String header) {
        String[] cells = header.split("\t", -1);
        if (cells.length < 5 || !"tiny".equals(cells[0]) || !"2".equals(cells[1])) {
            throw new IllegalStateException("不是 tiny v2 头行（需 tiny\\t2\\t<小版本>\\t<命名空间>…）: " + header);
        }
        List<String> namespaces = List.of(cells).subList(3, cells.length);
        for (String namespace : namespaces) {
            if (namespace.isEmpty()) {
                throw new IllegalStateException("tiny v2 头行里有空命名空间: " + header);
            }
        }
        return new TinyTableShape(header, List.copyOf(namespaces));
    }

    String namespaceList() {
        return String.join(",", namespaces);
    }

    String memberDescriptorNamespace() {
        return namespaces.get(0);
    }
}
